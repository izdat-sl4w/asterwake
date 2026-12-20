// Local LAN peers and interfaces for DM_NETWORK=lan on Android/Linux: see dm_lan_peers.h.
// Explicit peers (DM_LAN_PEERS) may be on the local Wi-Fi/Ethernet or on Tailscale (100.64.0.0/10); on-link peers are the subnets of the
// up broadcast LAN interfaces (Wi-Fi, Ethernet, USB tethering), never cellular or loopback.
#include "hle.h"
#include "dm_lan_peers.h"
#include <arpa/inet.h>
#include <ifaddrs.h>
#include <net/if.h>
#include <netinet/in.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static uint32_t g_peers[DM_NET_LAN_PEER_CAP];
static size_t g_npeers;
static _Atomic int g_parsed;

static int lan_if_name(const char *name) {
    if (!name || !*name) return 0;
    static const char *const excluded[] = {"pdp", "rmnet", "ccmni", "tun", "tailscale", "wg", "utun", "ipsec", "awdl", "llw", "dummy",
                                           "sit", "ip6tnl", "gre", "erspan", "vti", "ifb", "p2p", NULL};
    for (int i = 0; excluded[i]; i++) if (!strncmp(name, excluded[i], strlen(excluded[i]))) return 0;
    return 1;
}
static int lan_if_candidate(const struct ifaddrs *p) {
    unsigned need = IFF_UP | IFF_RUNNING;
    return p->ifa_addr && p->ifa_addr->sa_family == AF_INET && (p->ifa_flags & need) == need &&
        !(p->ifa_flags & (IFF_LOOPBACK | IFF_POINTOPOINT)) && lan_if_name(p->ifa_name);
}
static int if_ipv4(const struct ifaddrs *p, uint32_t *ip) {
    if (!p->ifa_addr || p->ifa_addr->sa_family != AF_INET) return 0;
    *ip = ((const struct sockaddr_in *)p->ifa_addr)->sin_addr.s_addr;
    return 1;
}
static int is_tailscale_range(uint32_t addr_n) {
    uint32_t h = ntohl(addr_n);
    return (h & 0xffc00000u) == 0x64400000u;   // 100.64.0.0/10
}
static int is_tailscale_if(const struct ifaddrs *p, uint32_t *ip) {
    uint32_t a = 0;
    if (!(p->ifa_flags & IFF_UP) || !if_ipv4(p, &a) || !is_tailscale_range(a)) return 0;
    if (p->ifa_name && (!strncmp(p->ifa_name, "tun", 3) || !strncmp(p->ifa_name, "tailscale", 9) || !strncmp(p->ifa_name, "wg", 2))) { if (ip) *ip = a; return 1; }
    return 0;
}
static int own_address(uint32_t addr) {
    struct ifaddrs *list = NULL;
    if (getifaddrs(&list)) return 0;
    int own = 0;
    for (const struct ifaddrs *p = list; p && !own; p = p->ifa_next) {
        uint32_t ip = 0;
        if ((p->ifa_flags & IFF_UP) && if_ipv4(p, &ip) && ip == addr) own = 1;
    }
    freeifaddrs(list);
    return own;
}
static unsigned iface_for_exact_ip(uint32_t addr) {
    struct ifaddrs *list = NULL;
    if (getifaddrs(&list)) return 0;
    unsigned index = 0;
    for (const struct ifaddrs *p = list; p && !index; p = p->ifa_next) {
        uint32_t ip = 0;
        if ((p->ifa_flags & IFF_UP) && if_ipv4(p, &ip) && ip == addr) index = if_nametoindex(p->ifa_name);
    }
    freeifaddrs(list);
    return index;
}
// The interface the routing table uses for addr: connect a UDP socket (sends nothing) and match its chosen source address to an interface.
static unsigned route_ifindex(uint32_t addr) {
    int s = socket(AF_INET, SOCK_DGRAM, 0);
    if (s < 0) return 0;
    struct sockaddr_in to = {.sin_family = AF_INET, .sin_port = htons(9), .sin_addr.s_addr = addr}, me = {0};
    socklen_t n = sizeof me;
    unsigned index = 0;
    if (!connect(s, (struct sockaddr *)&to, sizeof to) && !getsockname(s, (struct sockaddr *)&me, &n) && me.sin_family == AF_INET && me.sin_addr.s_addr)
        index = iface_for_exact_ip(me.sin_addr.s_addr);
    close(s);
    return index;
}
static unsigned tailscale_ifindex(void) {
    struct ifaddrs *list = NULL;
    if (getifaddrs(&list)) return 0;
    unsigned index = 0;
    for (const struct ifaddrs *p = list; p && !index; p = p->ifa_next)
        if (is_tailscale_if(p, NULL)) index = if_nametoindex(p->ifa_name);
    freeifaddrs(list);
    return index;
}
static int explicit_peer(uint32_t addr) {
    for (size_t i = 0; i < g_npeers; i++) if (g_peers[i] == addr) return 1;
    return 0;
}
static void parse_peers_locked(void) {
    g_npeers = 0;
    const char *env = getenv("DM_LAN_PEERS");
    if (!env || !*env) return;
    char buf[1024];
    snprintf(buf, sizeof buf, "%s", env);
    char *save = NULL;
    for (char *tok = strtok_r(buf, ",; \t\r\n", &save); tok && g_npeers < DM_NET_LAN_PEER_CAP; tok = strtok_r(NULL, ",; \t\r\n", &save)) {
        struct in_addr a;
        if (inet_pton(AF_INET, tok, &a) != 1) { LOGQ(net, "lan: ignoring DM_LAN_PEERS entry '%s' (not an IPv4 address)", tok); continue; }
        uint32_t ip = a.s_addr, h = ntohl(ip);
        if (!ip || ip == INADDR_BROADCAST || (h >> 28) == 0xe || own_address(ip)) { LOGQ(net, "lan: ignoring DM_LAN_PEERS entry %s (not a peer address)", tok); continue; }
        int dup = 0;
        for (size_t i = 0; i < g_npeers; i++) if (g_peers[i] == ip) { dup = 1; break; }
        if (!dup) g_peers[g_npeers++] = ip;
    }
}
static void ensure_parsed(void) {
    if (atomic_load_explicit(&g_parsed, memory_order_acquire)) return;
    pthread_mutex_lock(&g_lock);
    if (!atomic_load(&g_parsed)) {
        parse_peers_locked();
        if (g_npeers) {
            char list[256] = "";
            for (size_t i = 0; i < g_npeers; i++) {
                struct in_addr a = {.s_addr = g_peers[i]};
                char one[INET_ADDRSTRLEN];
                if (inet_ntop(AF_INET, &a, one, sizeof one) && strlen(list) + strlen(one) + 2 < sizeof list) { if (i) strncat(list, ",", sizeof list - strlen(list) - 1); strncat(list, one, sizeof list - strlen(list) - 1); }
            }
            LOGQ(net, "lan: explicit peers %zu: %s", g_npeers, list);
        }
        atomic_store_explicit(&g_parsed, 1, memory_order_release);
    }
    pthread_mutex_unlock(&g_lock);
}

void dm_lan_discovery_start(void) { ensure_parsed(); }

unsigned dm_lan_peer_interface(uint32_t addr) {
    if (!addr || addr == INADDR_BROADCAST) return 0;
    if ((ntohl(addr) >> 24) == 127) return if_nametoindex("lo");
    uint32_t h = ntohl(addr);
    if ((h >> 28) == 0xe) return 0;   // multicast
    ensure_parsed();
    pthread_mutex_lock(&g_lock);
    int explicit_ = explicit_peer(addr);
    pthread_mutex_unlock(&g_lock);
    if (explicit_) {
        unsigned index = route_ifindex(addr);
        if (!index && is_tailscale_range(addr)) index = tailscale_ifindex();
        return index;
    }
    if (is_tailscale_range(addr)) {
        // The synthetic /10 broadcast address is a fanout destination, not a unicast peer.
        if (addr == htonl(0x647fffffu) || addr == htonl(0x64400000u)) return 0;
        unsigned ts = tailscale_ifindex();
        if (ts) return ts;
    }
    // On-link LAN peer: a subnet of an up broadcast LAN interface, excluding this device and network/broadcast addresses; longest prefix wins.
    struct ifaddrs *list = NULL;
    if (getifaddrs(&list)) return 0;
    unsigned best = 0;
    uint32_t best_mask = 0;
    for (const struct ifaddrs *p = list; p; p = p->ifa_next) {
        if (!lan_if_candidate(p)) continue;
        uint32_t ip = 0;
        if (!if_ipv4(p, &ip)) continue;
        if (ip == addr) { best = 0; best_mask = 0xffffffffu; break; }
        if (!p->ifa_netmask || p->ifa_netmask->sa_family != AF_INET) continue;
        uint32_t mask = ((const struct sockaddr_in *)p->ifa_netmask)->sin_addr.s_addr;
        uint32_t hmask = ntohl(mask);
        if (!mask || (~hmask) <= 1) continue;
        if ((addr & mask) != (ip & mask)) continue;
        if (addr == (ip & mask) || addr == (ip | ~mask)) continue;
        if (!best || hmask > best_mask) { best = if_nametoindex(p->ifa_name); best_mask = hmask; }
    }
    freeifaddrs(list);
    return best;
}

size_t dm_lan_peer_addresses(uint32_t *out, size_t capacity) {
    ensure_parsed();
    pthread_mutex_lock(&g_lock);
    size_t n = capacity < g_npeers ? capacity : g_npeers;
    if (out && n) memcpy(out, g_peers, n * sizeof *out);
    pthread_mutex_unlock(&g_lock);
    return n;
}

// The IPv4 address and mask nifm reports in LAN mode, in network byte order: the default-route LAN interface (Wi-Fi/Ethernet) when there is one,
// else the Tailscale interface with the 100.64.0.0/10 mask (as mkw-recomp does: the game refuses a /32). -1 when neither exists.
int dm_lan_wifi_ipconfig(uint32_t *address, uint32_t *mask) {
    if (address) *address = 0;
    if (mask) *mask = 0;
    struct ifaddrs *list = NULL;
    if (getifaddrs(&list)) return -1;
    uint32_t route_src = 0;
    {
        int s = socket(AF_INET, SOCK_DGRAM, 0);
        if (s >= 0) {
            struct sockaddr_in to = {.sin_family = AF_INET, .sin_port = htons(9), .sin_addr.s_addr = htonl(0xc0000201)}, me = {0};
            socklen_t n = sizeof me;
            if (!connect(s, (struct sockaddr *)&to, sizeof to) && !getsockname(s, (struct sockaddr *)&me, &n) && me.sin_family == AF_INET) route_src = me.sin_addr.s_addr;
            close(s);
        }
    }
    int found = -1;
    for (int pass = route_src ? 0 : 1; pass < 2 && found; pass++) {
        for (const struct ifaddrs *p = list; p; p = p->ifa_next) {
            if (!lan_if_candidate(p)) continue;
            uint32_t ip = 0;
            if (!if_ipv4(p, &ip)) continue;
            if (!pass && ip != route_src) continue;
            uint32_t m = p->ifa_netmask && p->ifa_netmask->sa_family == AF_INET ? ((const struct sockaddr_in *)p->ifa_netmask)->sin_addr.s_addr : 0;
            if (address) *address = ip;
            if (mask) *mask = m ? m : htonl(0xffffff00u);
            found = 0;
            break;
        }
    }
    if (found) {
        for (const struct ifaddrs *p = list; p; p = p->ifa_next) {
            uint32_t ip = 0;
            if (!is_tailscale_if(p, &ip)) continue;
            if (address) *address = ip;
            if (mask) *mask = htonl(0xffc00000u);   // 255.192.0.0: 100.64.0.0/10
            found = 0;
            break;
        }
    }
    freeifaddrs(list);
    return found;
}

const dm_lan_hooks_t *dm_lan_hooks(void) {
    static const dm_lan_hooks_t hooks = {
        .start = dm_lan_discovery_start,
        .peer_interface = dm_lan_peer_interface,
        .peer_addresses = dm_lan_peer_addresses,
        .wifi_ipconfig = dm_lan_wifi_ipconfig,
    };
    return &hooks;
}

__attribute__((constructor)) static void lan_register_hooks(void) {
    dm_net_set_lan_hooks(dm_lan_hooks());
}

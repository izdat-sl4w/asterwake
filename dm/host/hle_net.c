// Network services stay offline by default. DM_NETWORK=lan / online (net_socket.h) puts the game's sockets and event descriptors on the host instead (hle_net_backend.c), and nifm reports the interface.
// Offline, cuts: nifm reports no network; socket only hooks up Initialize (returns success, creates no session), the rest of socket/ssl/friends are hooked up as failures when they come into use.
#include "hle.h"
#include "hle_net.h"
#include "hle_coop.h"
#include "net_socket.h"
#include <stdatomic.h>
#include <stddef.h>
#include <errno.h>
#include <pthread.h>
#include <time.h>

HLE_FORCE("_ZN2nn6socket10InitializeERKNS0_6ConfigE", "connects to the bsd socket service; offline, creates no session (cut)", Result, h_socket_Initialize, const void *cfg) { (void)cfg; return RES_OK; }
// SDK 21 (Star Fox) inlines nn::socket::Initialize(const Config &) into the game, and the service connection is this call
HLE_FORCE("_ZN2nn6socket8internal10InitializeEi", "connects to the bsd socket service; offline, creates no session (cut)", Result, h_socket_InitializeInternal, int n) { (void)n; return RES_OK; }
HLE_FORCE("_ZN2nn4nifm10InitializeEv", "connects to the nifm network management service; offline (cut)", Result, h_nifm_Initialize, void) { return RES_OK; }
// The request is asynchronous on Horizon: SubmitNetworkRequest only hands it to the nifm service, and IsNetworkRequestOnHold stays true until the service has evaluated it, so a query
// right after the submission finds it on hold. Pikmin 4 (Unreal Engine 4.26, main+0x203f3b0) relies on that: it starts its BCAT thread, whose Run (main+0x203f510) sets its status
// to 2, submits, waits while on hold and sets 6 (done, offline), and only then stores status 1 itself; answered at once, a thread that ran first finished before that store, the 1 stayed,
// and the boot state machine (main+0x1f2f764, state 7) waited for the status forever at the black loading screen (about 1 boot in 6, 3 in 4 with four at once). Pikmin 4 sleeps 10 ms
// between its queries, so a request that is on hold at the first query is all it needs.
// Each query is an IPC to the nifm service on Horizon, which evaluates the request as it serves them (offline, a rejection), so the request is on hold for the first query after
// the submission and settled at the next. The hold used to be 50 ms of host time: Hades' NetworkPollThread (main+0x27aaa0) polls with SleepThread(0) and cancels after 2,000
// queries, 2,000 IPCs on the Switch but 0.1 ms here, so it cancelled and submitted again forever (1.17 billion queries a minute, a host core). Its stamp, now_ns() | 1, also read
// as settled at once whenever the next query came within the same 42 ns clock tick (30% of Hades' submissions)
static _Atomic int g_nifm_hold;   // queries the pending request still answers "on hold" (0 = none, or settled)
static _Atomic int g_nifm_submitted;   // a request is pending; in network mode it settles as accepted when the host has an interface
static _Atomic int g_nifm_local_mode;   // SetLocalNetworkMode(true): local wireless / LAN local mode active in network mode
HLE_FORCE("_ZN2nn4nifm20SubmitNetworkRequestEv", "the request is on hold for the first query, then settles: unavailable offline, the interface's state in network mode", void, h_nifm_Submit, void) {
    if (dm_net_enabled()) atomic_store(&g_nifm_submitted, 1);
    atomic_store(&g_nifm_hold, 1);
    NET_TRACE("nifm::SubmitNetworkRequest");
}
HLE_FORCE("_ZN2nn4nifm20CancelNetworkRequestEv", "drops the pending request", void, h_nifm_Cancel, void) {
    if (dm_net_enabled()) atomic_store(&g_nifm_submitted, 0);
    atomic_store(&g_nifm_hold, 0);
    NET_TRACE("nifm::CancelNetworkRequest");
}
HLE_FORCE("_ZN2nn4nifm22IsNetworkRequestOnHoldEv", "offline: on hold for the first query after the submission", int, h_nifm_OnHold, void) {
    int h = atomic_load(&g_nifm_hold);
    while (h > 0 && !atomic_compare_exchange_weak(&g_nifm_hold, &h, h - 1)) {}
    NET_TRACE("nifm::IsNetworkRequestOnHold -> %d", h > 0);
    return h > 0;
}
void dm_nifm_set_local_mode(int on) {
    if (dm_net_enabled()) atomic_store(&g_nifm_local_mode, !!on);
}
// Network mode answers from the host interface once a submitted request has settled or local network mode is active, so the on-hold sequence above stays the same in both modes
static int nifm_ready(void) {
    return dm_net_enabled() && ((atomic_load(&g_nifm_submitted) && !atomic_load(&g_nifm_hold)) || atomic_load(&g_nifm_local_mode));
}
static int nifm_available(void) { return nifm_ready() && !dm_net_ipconfig(NULL, NULL); }
void dm_nifm_submit_wait(void) {
    if (!dm_net_enabled()) return;
    atomic_store(&g_nifm_submitted, 1);
    atomic_store(&g_nifm_hold, 0);   // SubmitNetworkRequestAndWait evaluates the request before returning
}
uint32_t dm_nifm_config(uint32_t *ip, uint32_t *mask, uint32_t *gateway, uint32_t *dns0, uint32_t *dns1) {
    uint32_t *p[5] = {ip, mask, gateway, dns0, dns1}; for (int i = 0; i < 5; i++) if (p[i]) *p[i] = 0;
    uint32_t a = 0, m = 0;
    if (dm_net_ipconfig(&a, &m)) return RES_FAIL;
    if (ip) *ip = a;
    if (mask) *mask = m;
    return RES_OK;
}
uint32_t dm_nifm_primary(uint32_t *ip) {
    if (ip) *ip = 0;
    uint32_t a = 0;
    if (!ip || dm_net_ipconfig(&a, NULL)) return RES_FAIL;
    *ip = a; return RES_OK;
}
// DM_ONLINE=1 (hle.h dm_online): the network is available and has a private address; no socket works, so nothing leaves the host
HLE_FORCE("_ZN2nn4nifm18IsNetworkAvailableEv", "offline: the network is unavailable (online with DM_ONLINE=1); network mode: the settled request and the host interface", int, h_nifm_Available, void) {
    int r = dm_net_enabled() ? nifm_available() : dm_online();
    NET_TRACE("nifm::IsNetworkAvailable -> %d", r);
    return r;
}
// Returns bool (`and w0, w0, #1`, Metroid Dread's sdk+0x336210): whether the system's network screen resolved the error
HLE_FORCE("_ZN2nn4nifm31HandleNetworkRequestErrorResultEv", "offline: not resolved, shows no system network screen; network mode: resolved when available", unsigned, h_nifm_HandleErr, void) { return (unsigned)(dm_net_enabled() && nifm_available()); }
HLE_FORCE("_ZN2nn4nifm26GetCurrentPrimaryIpAddressEPNS_6socket6InAddrE", "offline: no IP (192.168.1.2 with DM_ONLINE=1); network mode: the host interface's IPv4 address", Result, h_nifm_GetIp, uint32_t *a) {
    if (dm_net_enabled()) return dm_nifm_primary(a);
    if (a) { static const uint8_t ip[4] = {192, 168, 1, 2}; if (dm_online()) memcpy(a, ip, 4); else *a = 0; }
    NET_TRACE("nifm::GetCurrentPrimaryIpAddress -> %s", dm_online() ? "192.168.1.2" : "fail");
    return dm_online() ? RES_OK : RES_FAIL;
}
HLE_FORCE("_ZN2nn4nifm22GetCurrentProxySettingEPNS0_12ProxySettingE", "offline: fails (no proxy setting; DM_ONLINE=1: succeeds, proxy disabled)", Result, h_nifm_GetProxy, void *p) {
    // nn::nifm::ProxySetting (0xaa bytes): byte 0 = enabled. The game's HTTP layer (libcurl, main+0x1566948 / +0x1769210) reads a failure and a disabled proxy alike as no proxy; online, the call a console with a connection answers
    if (dm_net_enabled()) return RES_FAIL;
    if (dm_online() && p) memset(p, 0, 0xaa);
    NET_TRACE("nifm::GetCurrentProxySetting -> %s", dm_online() ? "ok, disabled" : "fail");
    return dm_online() ? RES_OK : RES_FAIL;
}
// ---------- nsd server name resolution / pctl free communication: networking, out of scope ----------
// Offline, cut: fails. DM_ONLINE=1: succeeds with the name unchanged (nn::nsd::Fqdn: 256 bytes of text), as the service does for a name its setting file does not rename; the socket calls that follow still fail (hle_offline.c)
static Result nsd_resolve(const char *fn, void *out, const void *in) {
    int ok = dm_online() || dm_net_enabled();
    NET_TRACE("nsd::%s \"%.80s\" -> %s", fn, in ? (const char *)in : "?", ok ? "same name" : "fail");
    if (!ok || !out || !in) return RES_FAIL;
    if (out != in) memcpy(out, in, 256);
    return RES_OK;
}
HLE_FORCE("_ZN2nn3nsd7ResolveEPNS0_4FqdnERKS1_", "server name resolution, networking out of scope; cut", Result, h_nsd_Resolve, void *out, const void *in) { return nsd_resolve("Resolve", out, in); }
HLE_FORCE("_ZN2nn3nsd9ResolveExEPNS0_4FqdnERKS1_", "server name resolution, networking out of scope; cut", Result, h_nsd_ResolveEx, void *out, const void *in) { return nsd_resolve("ResolveEx", out, in); }
HLE_FORCE("nnsslInitialize", "connects to the ssl service; the network library's global init needs it to succeed, offline creates no session (cut)", Result, h_ssl_Initialize, void) { return RES_OK; }
HLE_FORCE("nnsslFinalize", "pairs with nnsslInitialize (cut)", Result, h_ssl_Finalize, void) { return RES_OK; }

// ---------- socket: offline, all calls that contact the service return -1 in BSD convention, error code ENETDOWN ----------
// Not cut: Inet* / nnsocketInet* byte order and address text conversion (pure computation).
#define SK_ENETDOWN 50                  // Horizon sockets use FreeBSD error codes
static __thread int t_skerr = SK_ENETDOWN;
static int sk_fail(void) { t_skerr = SK_ENETDOWN; return -1; }
// The game's own errno, in network mode. On Horizon nn::socket's errno is the C library's: detail::SetLastErrno and GetLastErrno write and read *__errno_location(),
// and code such as gRPC's reads errno itself. Routing dm_sk_errno / dm_sk_set_errno through *__errno_location() keeps every socket hook in sync; offline nothing changes.
static int *(*g_guest_errno)(void);
static _Atomic int g_guest_errno_ready;
static pthread_once_t g_guest_errno_once = PTHREAD_ONCE_INIT;
static void sk_find_guest_errno(void) {
    g_guest_errno = (int *(*)(void))guest_sym("__errno_location");
    atomic_store_explicit(&g_guest_errno_ready, 1, memory_order_release);
}
static int *sk_guest_errno(void) {
    if (!dm_net_enabled()) return NULL;
    if (!atomic_load_explicit(&g_guest_errno_ready, memory_order_acquire)) pthread_once(&g_guest_errno_once, sk_find_guest_errno);
    return g_guest_errno ? g_guest_errno() : NULL;
}
int dm_sk_errno(void) { int *e = sk_guest_errno(); return e ? *e : t_skerr; }
void dm_sk_set_errno(int error) { t_skerr = error; int *e = sk_guest_errno(); if (e) *e = error; }
void dm_sk_seterr(int e) { dm_sk_set_errno(e); }
int dm_sk_geterr(void) { return t_skerr; }   // hle_coop.c: the co-op module's BSD errno
// Network mode owns descriptors from DM_NET_FD_BASE up (sockets and EventFd counters of hle_net_backend.c); offline and co-op descriptors stay below.
static int sk_net(int fd) { return dm_net_enabled() && dm_net_owns(fd); }
#define SKF(m, cname, ...) HLE_FORCE(m, "bsd socket service (cut): returns -1/ENETDOWN", int, cname, __VA_ARGS__)
// Poll / Select with nothing to wait on: the host creates no socket, so a game's descriptors are all -1, or it passes none. POSIX and Horizon's bsd service ignore negative
// descriptors and wait out the timeout, returning 0. Failing at once made Dark Souls Remastered's network thread ("NexusRevolution Socket", main+0x92c7c4) spin a core at 100%
// on Poll(fds, 0, 33 ms), 11,000 calls a second. An endless wait on nothing never returns on hardware; here it returns 0 after 100 ms: a thread in a host hook pauses for a garbage
// collector (IL2CPP's, hle_thread.c) only once the hook returns, and the caller can still see a shutdown
void dm_guest_sleep_ns(int64_t ns);
#ifndef __ANDROID__
// Standalone socket tests link this file without the guest scheduler.
__attribute__((weak)) void dm_thread_native_wait(int entering) { (void)entering; }
#endif
static int g_net_native_wait;
static void net_wait_init(void) {
    const char *e = getenv("DM_NET_NATIVE_WAIT");
    g_net_native_wait = !e || !*e || strcmp(e, "0") != 0;   // on unless =0
}
static int net_native_wait(void) {
    static pthread_once_t once = PTHREAD_ONCE_INIT;
    pthread_once(&once, net_wait_init);
    return g_net_native_wait;
}
static void sk_sleep_ns(int64_t ns) {
    int native = ns > 0 && net_native_wait();
    if (native) dm_thread_native_wait(1);
    dm_guest_sleep_ns(ns);
    if (native) dm_thread_native_wait(0);
}
static int sk_idle(int64_t ms) { sk_sleep_ns((ms < 0 ? 100 : ms) * 1000000); return 0; }

// ---------- eventfd: a local counter, not networking, so it is served offline as well ----------
// nn::socket::EventFd is Linux's eventfd on the bsd service: a 64-bit counter that write adds to and read takes (all of it, or 1 with the semaphore flag), readable while
// it is not zero. On a console it works with no network. gRPC (in Nintendo's online library, NPLN) wakes its poller through one: The Legend of Zelda: Ocarina of Time
// (0400486024DEC000) starts that library at boot, its poll engine's initializer (main+0x21f1280) found no wakeup fd while every socket call failed, no engine started and
// gRPC aborted (main+0x21f0c7c). Descriptors 512..575: below select's 1024, and the host makes no other descriptor. Flags as Horizon numbers them (gRPC passes 6:
// nonblocking + close-on-exec); fcntl's O_NONBLOCK, F_GETFL and F_SETFL are FreeBSD's. A failed read or write also sets the C library's errno, which gRPC reads
// (Linux numbers: EAGAIN 11, EINTR 4), beside the socket error code
enum { EFD_BASE = 512, EFD_MAX = 64, EFD_SEMAPHORE = 1, EFD_NONBLOCK = 4, SK_O_NONBLOCK = 4, SK_F_GETFD = 1, SK_F_SETFD = 2, SK_F_GETFL = 3, SK_F_SETFL = 4 };
enum { SK_EBADF = 9, SK_EAGAIN = 35, SK_EINVAL = 22, LIBC_EBADF = 9, LIBC_EAGAIN = 11, LIBC_EINVAL = 22 };
enum { SK_POLLIN = 1, SK_POLLOUT = 4, SK_POLLNVAL = 0x20, SK_POLLRDNORM = 0x40, SK_POLLWRNORM = 4 };
static struct { int used, nonblock, sem; uint64_t count; } g_efd[EFD_MAX];
static pthread_mutex_t g_efd_mu = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_efd_cv = PTHREAD_COND_INITIALIZER;   // broadcast on every change of a counter
static int efd_slot(int fd) { int i = fd - EFD_BASE; return i >= 0 && i < EFD_MAX && g_efd[i].used ? i : -1; }   // caller holds g_efd_mu
static int efd_err(int sk, int libc) {   // -1 with the socket error code and the guest's errno
    static int *(*loc)(void); t_skerr = sk;
    if (!loc) loc = guest_sym("__errno_location");
    if (loc) *loc() = libc;
    return -1;
}
static int efd_wait(int64_t ms) {   // waits for a change of any counter, at most ms (< 0: 100 ms, as an endless wait, sk_idle); 0 when the time is up. Caller holds g_efd_mu
    struct timespec ts; clock_gettime(CLOCK_REALTIME, &ts);
    int64_t ns = ts.tv_nsec + (ms < 0 || ms > 100 ? 100 : ms) * 1000000;
    ts.tv_sec += ns / 1000000000; ts.tv_nsec = ns % 1000000000;
    int native = net_native_wait();
    if (native) dm_thread_native_wait(1);
    int r = pthread_cond_timedwait(&g_efd_cv, &g_efd_mu, &ts);
    if (native) dm_thread_native_wait(0);
    return r != ETIMEDOUT;
}
static int efd_close(int fd) {   // 1 when fd was an eventfd (now closed)
    pthread_mutex_lock(&g_efd_mu); int i = efd_slot(fd); if (i >= 0) g_efd[i].used = 0; pthread_mutex_unlock(&g_efd_mu);
    return i >= 0;
}
static int efd_fcntl(int fd, int cmd, long arg, int *out) {   // 1 when fd was an eventfd (*out: the result)
    pthread_mutex_lock(&g_efd_mu); int i = efd_slot(fd);
    if (i >= 0) {
        if (cmd == SK_F_GETFL) *out = g_efd[i].nonblock ? SK_O_NONBLOCK : 0;
        else if (cmd == SK_F_SETFL) { g_efd[i].nonblock = (arg & SK_O_NONBLOCK) != 0; *out = 0; }
        else if (cmd == SK_F_GETFD || cmd == SK_F_SETFD) *out = 0;   // close-on-exec: no exec here
        else *out = efd_err(SK_EINVAL, LIBC_EINVAL);
    }
    pthread_mutex_unlock(&g_efd_mu); return i >= 0;
}
HLE_FORCE("_ZN2nn6socket7EventFdEmNS0_12EventFdFlagsE", "a host counter descriptor: the offline service's, or the transport's in network mode", int, h_sk_EventFd, uint64_t v, int f) {
    if (dm_net_enabled()) return dm_net_eventfd(v, f);
    pthread_mutex_lock(&g_efd_mu); int i = 0;
    while (i < EFD_MAX && g_efd[i].used) i++;
    if (i < EFD_MAX) { g_efd[i].used = 1; g_efd[i].count = v; g_efd[i].nonblock = (f & EFD_NONBLOCK) != 0; g_efd[i].sem = (f & EFD_SEMAPHORE) != 0; }
    pthread_mutex_unlock(&g_efd_mu);
    if (i == EFD_MAX) { LOG("[RED] eventfd: more than %d open", EFD_MAX); return efd_err(24, 24); }   // EMFILE
    { static _Atomic int once; if (!atomic_exchange(&once, 1)) LOGQ(net, "eventfd: served by the host (first: descriptor %d, flags %#x)", EFD_BASE + i, f); }
    return EFD_BASE + i;
}
HLE_FORCE("_ZN2nn6socket11EventFdReadEiPm", "reads the host counter", int, h_sk_EventFdRead, int fd, uint64_t *v) {
    if (dm_net_enabled()) { uint64_t c = 0; int r = dm_net_eventfd_read(fd, &c); if (!r && v) *v = c; return r; }
    pthread_mutex_lock(&g_efd_mu); int i;
    while ((i = efd_slot(fd)) >= 0 && !g_efd[i].count && !g_efd[i].nonblock) efd_wait(-1);
    int r = i < 0 ? -2 : !g_efd[i].count ? -1 : 0;
    if (!r) { uint64_t take = g_efd[i].sem ? 1 : g_efd[i].count; g_efd[i].count -= take; if (v) *v = take; pthread_cond_broadcast(&g_efd_cv); }
    pthread_mutex_unlock(&g_efd_mu);
    return r == -2 ? efd_err(SK_EBADF, LIBC_EBADF) : r ? efd_err(SK_EAGAIN, LIBC_EAGAIN) : 0;
}
HLE_FORCE("_ZN2nn6socket12EventFdWriteEim", "adds to the counter and wakes its pollers", int, h_sk_EventFdWrite, int fd, uint64_t v) {
    if (dm_net_enabled()) return dm_net_eventfd_write(fd, v);
    pthread_mutex_lock(&g_efd_mu); int i;
    if (v == UINT64_MAX) { pthread_mutex_unlock(&g_efd_mu); return efd_err(SK_EINVAL, LIBC_EINVAL); }
    while ((i = efd_slot(fd)) >= 0 && g_efd[i].count > UINT64_MAX - 1 - v && !g_efd[i].nonblock) efd_wait(-1);
    int r = i < 0 ? -2 : g_efd[i].count > UINT64_MAX - 1 - v ? -1 : 0;
    if (!r) { g_efd[i].count += v; pthread_cond_broadcast(&g_efd_cv); }
    pthread_mutex_unlock(&g_efd_mu);
    return r == -2 ? efd_err(SK_EBADF, LIBC_EBADF) : r ? efd_err(SK_EAGAIN, LIBC_EAGAIN) : 0;
}

typedef struct { int32_t fd; int16_t events, revents; } sk_pollfd;
static int efd_ready(int i, int ev) {   // the poll events an eventfd has now. Caller holds g_efd_mu
    return (ev & (SK_POLLIN | SK_POLLRDNORM) & (g_efd[i].count ? ~0 : 0)) | (ev & (SK_POLLOUT | SK_POLLWRNORM) & (g_efd[i].count < UINT64_MAX - 1 ? ~0 : 0));
}
// Poll: eventfds are waited on (in slices of at most 100 ms, as an endless wait, sk_idle). A descriptor the host never made (it creates no socket) reports no event: Star Fox's HTTP
// thread polls two with a zero timeout, its wake-up eventfd that failed (-1) and a garbage one, and takes any failure but EINTR as fatal (main+0xbe2efc4). On a console a socket with
// nothing to say reports no event at the timeout, so that is the answer for every such descriptor: nothing ready, the timeout waited out, 0. Failing with ENETDOWN here made the loop abort
// DM_COOP: a poll that has one of the co-op module's virtual sockets in it (descriptors COOP_FD_BASE.. made by coop_vnet_socket) waits in short slices over both kinds: the module's queues for
// the virtual ones (coop_vnet_poll with no wait), the eventfd table for the others. A wait of -1 is the usual 100 ms idle, as sk_idle. The list is passed to the module 64 descriptors at
// a time, so one of any length gets every revents written
static int coop_mixed_poll(coop_node *cn, sk_pollfd *p, uint64_t n, int ms) {
    int64_t left = ms < 0 ? 100 : ms;
    for (;;) {
        int ready = 0;
        for (uint64_t base = 0; base < n;) {
            coop_pollfd v[64];
            uint64_t count = n - base < 64 ? n - base : 64;
            for (uint64_t i = 0; i < count; i++) {
                uint64_t at = base + i;
                int virt = p[at].fd >= COOP_FD_BASE && coop_vnet_is(cn, p[at].fd);
                v[i].fd = virt ? p[at].fd : -1;
                v[i].events = p[at].events;
                v[i].revents = 0;
            }
            int poll_result = coop_vnet_poll(cn, v, count, 0);
            if (poll_result < 0) return dm_coop_ret(poll_result);
            pthread_mutex_lock(&g_efd_mu);
            for (uint64_t i = 0; i < count; i++) {
                uint64_t at = base + i;
                if (v[i].fd >= 0) p[at].revents = v[i].revents;
                else {
                    int k = p[at].fd >= 0 ? efd_slot(p[at].fd) : -1;
                    p[at].revents = (int16_t)(k >= 0 ? efd_ready(k, p[at].events) : 0);
                }
                ready += p[at].revents != 0;
            }
            pthread_mutex_unlock(&g_efd_mu);
            base += count;
        }
        if (ready || left <= 0) return ready;
        sk_sleep_ns(2000000);
        left -= 2;
    }
}
int dm_sk_poll(void *fds, uint64_t n, int ms) {   // also hle_offline.c's plain pollfd form
    { coop_node *cn = dm_coop_node(); if (cn) { sk_pollfd *q = fds; for (uint64_t i = 0; i < n; i++) if (q[i].fd >= COOP_FD_BASE && coop_vnet_is(cn, q[i].fd)) return coop_mixed_poll(cn, q, n, ms); } }
    sk_pollfd *p = fds;
    if (dm_net_enabled()) {
        int net = 0;
        for (uint64_t i = 0; i < n; i++) if (p && dm_net_owns(p[i].fd)) { net = 1; break; }
        if (net) {
            if (n > DM_NET_FD_END) { dm_sk_set_errno(SK_EINVAL); return -1; }
            for (uint64_t i = 0; i < n; i++) p[i].revents = 0;
            return dm_net_poll(fds, n, ms < 0 ? 100 : ms);
        }
    }
    int any = 0;
    pthread_mutex_lock(&g_efd_mu);
    for (uint64_t i = 0; i < n; i++) if (p[i].fd >= 0) {
        if (efd_slot(p[i].fd) >= 0) { any = 1; continue; }
        static int once; if (!once++) LOGQ(net, "socket: Poll of %llu descriptors with one the host never made (fd %d, events %#x; %d ms): nothing ready at the timeout", (unsigned long long)n, p[i].fd, p[i].events, ms);
    }
    if (!any) { pthread_mutex_unlock(&g_efd_mu); for (uint64_t i = 0; i < n; i++) p[i].revents = 0; return sk_idle(ms); }
    // A timeout over 100 ms is waited out in full, slice after slice, as a console's poll does (and sk_idle): ending at the first quiet slice returned 0 after 100 ms of a 2000 ms
    // poll and missed a write that came later. -1 is still one quiet 100 ms slice, as sk_idle
    int ready; struct timespec t0; clock_gettime(CLOCK_MONOTONIC, &t0);
    for (int64_t left = ms;;) {
        ready = 0;
        for (uint64_t i = 0; i < n; i++) { int k = p[i].fd >= 0 ? efd_slot(p[i].fd) : -1; p[i].revents = (int16_t)(k >= 0 ? efd_ready(k, p[i].events) : 0); ready += p[i].revents != 0; }
        if (ready || !left) break;   // ready, or the time is up
        if (!efd_wait(left) && left < 0) break;   // -1: a slice passed with no change
        if (left > 0) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); int64_t spent = (t.tv_sec - t0.tv_sec) * 1000 + (t.tv_nsec - t0.tv_nsec) / 1000000; left = spent < ms ? ms - spent : 0; }
    }
    pthread_mutex_unlock(&g_efd_mu);
    return ready;
}
// fd_set: 1024 bits; timeval: {i64 seconds, i64 microseconds}. Offline, only the eventfd table and co-op virtual descriptors can become ready;
// network mode watches the transport's descriptors too (sockets and eventfds from DM_NET_FD_BASE up).
int dm_sk_select(int nfds, const uint64_t *r, const uint64_t *w, const uint64_t *e, const int64_t *tv) {
    if (nfds < 0 || (tv && (tv[0] < 0 || tv[1] < 0 || tv[1] >= 1000000))) { dm_sk_set_errno(SK_EINVAL); return -1; }
    uint64_t *sets[3] = {(uint64_t *)r, (uint64_t *)w, (uint64_t *)e}, want[3][16] = {{0}}; int any = 0, net = 0;
    if (nfds > 1024) nfds = 1024;
    coop_node *cn = dm_coop_node();   // made (once) before the eventfd lock is taken
    pthread_mutex_lock(&g_efd_mu);
    for (int k = 0; k < 3; k++) for (int fd = 0; sets[k] && fd < nfds; fd++) if (sets[k][fd >> 6] >> (fd & 63) & 1) {
        int efd_ok = efd_slot(fd) >= 0, coop_ok = cn && fd >= COOP_FD_BASE && coop_vnet_is(cn, fd), net_ok = sk_net(fd);
        if (!efd_ok && !coop_ok && !net_ok) { pthread_mutex_unlock(&g_efd_mu); return sk_fail(); }
        if (net_ok) net = 1;
        want[k][fd >> 6] |= 1ull << (fd & 63); any = 1;
    }
    pthread_mutex_unlock(&g_efd_mu);
    int64_t ms = tv ? tv[0] * 1000 + tv[1] / 1000 : -1;
    if (!any) return sk_idle(ms);
    size_t cap = (size_t)(net ? nfds : EFD_MAX + DM_COOP_FD_MAX) * 3 + 4;
    sk_pollfd *p = calloc(cap, sizeof *p); unsigned char *from = calloc(cap, 1);
    if (!p || !from) { free(p); free(from); dm_sk_set_errno(12); return -1; }
    int np = 0, ev[3] = {SK_POLLIN, SK_POLLOUT, 2};
    for (int k = 0; k < 3; k++) for (int fd = 0; fd < nfds; fd++) if (want[k][fd >> 6] >> (fd & 63) & 1) {
        from[np] = (unsigned char)k; p[np++] = (sk_pollfd){fd, (int16_t)ev[k], 0};
    }
    int got = dm_sk_poll(p, (uint64_t)np, (int)ms);
    if (got < 0) { free(p); free(from); return got; }
    // A virtual/network socket can close after validation. Select reports EBADF, not Poll's POLLNVAL; leave all caller sets untouched on this error.
    for (int i = 0; i < np; i++) if (p[i].revents & SK_POLLNVAL) { free(p); free(from); return efd_err(SK_EBADF, LIBC_EBADF); }
    for (int k = 0; k < 3; k++) if (sets[k]) for (int fd = 0; fd < nfds; fd++) if (want[k][fd >> 6] >> (fd & 63) & 1) sets[k][fd >> 6] &= ~(1ull << (fd & 63));
    int count = 0;
    for (int i = 0; i < np; i++) {
        int k = from[i], fd = p[i].fd; int16_t rv = p[i].revents; int ready = 0;
        if (k == 0) ready = (rv & (SK_POLLIN | SK_POLLRDNORM)) || (net && (rv & (8 | 0x10)));
        else if (k == 1) ready = (rv & (SK_POLLOUT | SK_POLLWRNORM)) || (net && (rv & (8 | 0x10)));
        else ready = (rv & 2);   // POLLPRI: TCP urgent data
        if (ready) { sets[k][fd >> 6] |= 1ull << (fd & 63); count++; }
    }
    free(p); free(from);
    return count;
}

// ---------- descriptor operations shared by the SDK overloads in hle_net.c and hle_offline.c ----------
// Precedence: the optional co-op module's virtual descriptors (DM_COOP), then DM_NETWORK's host sockets, else the offline cut (EventFd only).
static void sk_trace_addr(char *buf, size_t n, const void *a) {
    const uint8_t *b = a;
    if (!b) { snprintf(buf, n, "-"); return; }
    snprintf(buf, n, "%u.%u.%u.%u:%u", b[4], b[5], b[6], b[7], (unsigned)((b[2] << 8) | b[3]));
}
int dm_sk_socket(int family, int type, int protocol) {
    coop_node *cn = dm_coop_node(); if (cn) return dm_coop_ret(coop_vnet_socket(cn, family, type, protocol));
    if (dm_net_enabled()) { int r = dm_net_socket(family, type, protocol); NET_TRACE("socket::Socket(%d, %d, %d) -> %d", family, type, protocol, r); return r; }
    return sk_fail();
}
int dm_sk_bind(int fd, const void *addr, unsigned size) {
    if (dm_coop_vfd(fd)) return dm_coop_ret(coop_vnet_bind(dm_coop_node(), fd, addr, size));
    if (dm_net_enabled()) {
        int r = dm_net_bind(fd, addr, size); char a[32]; sk_trace_addr(a, sizeof a, addr);
        NET_TRACE("socket::Bind(%d, %s) -> %d", fd, a, r); return r;
    }
    return sk_fail();
}
int dm_sk_connect(int fd, const void *addr, unsigned size) {
    if (dm_net_enabled()) {
        int r = dm_net_connect(fd, addr, size); char a[32]; sk_trace_addr(a, sizeof a, addr);
        NET_TRACE("socket::Connect(%d, %s) -> %d", fd, a, r); return r;
    }
    return sk_fail();
}
int dm_sk_listen(int fd, int backlog) { return dm_net_enabled() ? dm_net_listen(fd, backlog) : sk_fail(); }
int dm_sk_accept(int fd, void *addr, unsigned *size) { return dm_net_enabled() ? dm_net_accept(fd, addr, size) : sk_fail(); }
int dm_sk_close(int fd) {
    if (dm_coop_vfd(fd)) return dm_coop_ret(coop_vnet_close(dm_coop_node(), fd));
    if (dm_net_enabled()) return dm_net_close(fd);
    return efd_close(fd) ? 0 : sk_fail();
}
int dm_sk_name(int fd, void *addr, unsigned *size, int peer) {
    if (!peer && dm_coop_vfd(fd)) return dm_coop_ret(coop_vnet_getsockname(dm_coop_node(), fd, addr, size));
    if (dm_net_enabled()) return dm_net_name(fd, addr, size, peer);
    return sk_fail();
}
int dm_sk_shutdown(int fd, int how) {
    if (dm_coop_vfd(fd)) return 0;
    if (dm_net_enabled()) return dm_net_shutdown(fd, how);
    return sk_fail();
}
int dm_sk_fcntl(int fd, int command, int value) {
    if (dm_coop_vfd(fd)) return dm_coop_ret(coop_vnet_fcntl(dm_coop_node(), fd, command, value));
    if (dm_net_enabled()) return dm_net_fcntl(fd, command, value);
    int r; return efd_fcntl(fd, command, value, &r) ? r : sk_fail();
}
int dm_sk_setopt(int fd, int level, int option, const void *value, unsigned size) {
    if (dm_coop_vfd(fd)) return dm_coop_ret(coop_vnet_setsockopt(dm_coop_node(), fd, level, option, value, size));
    if (dm_net_enabled()) {
        int r = dm_net_sockopt(fd, level, option, (void *)value, &size, 1);
        if (r < 0 || option == 32 || option == 4 || option == 0x1007) NET_TRACE("socket::SetSockOpt(%d, level %#x, option %#x, size %u) -> %d", fd, level, option, size, r);
        return r;
    }
    return sk_fail();
}
int dm_sk_getopt(int fd, int level, int option, void *value, unsigned *size) {
    if (dm_coop_vfd(fd)) return dm_coop_ret(coop_vnet_getsockopt(dm_coop_node(), fd, level, option, value, size));
    if (dm_net_enabled()) return dm_net_sockopt(fd, level, option, value, size, 0);
    return sk_fail();
}
long dm_sk_sendto(int fd, const void *data, unsigned long size, int flags, const void *addr, unsigned addr_size) {
    if (dm_coop_vfd(fd)) return dm_coop_ret(coop_vnet_sendto(dm_coop_node(), fd, data, size, flags, addr, addr_size));
    if (dm_net_enabled()) {
        long r = dm_net_send(fd, data, size, flags, addr, addr_size); char a[32]; sk_trace_addr(a, sizeof a, addr);
        NET_TRACE("socket::SendTo(%d, %lu bytes, flags %#x, %s) -> %ld", fd, size, flags, a, r); return r;
    }
    return sk_fail();
}
long dm_sk_recvfrom(int fd, void *data, unsigned long size, int flags, void *addr, unsigned *addr_size) {
    if (dm_coop_vfd(fd)) return dm_coop_ret(coop_vnet_recvfrom(dm_coop_node(), fd, data, size, flags, addr, addr_size));
    if (dm_net_enabled()) {
        long r = dm_net_recv(fd, data, size, flags, addr, addr_size);
        if (r > 0) { char a[32]; sk_trace_addr(a, sizeof a, addr); NET_TRACE("socket::RecvFrom(%d, %lu bytes) <- %s", fd, (unsigned long)r, a); }
        return r;
    }
    return sk_fail();
}
long dm_sk_read(int fd, void *data, unsigned long size) {
    if (dm_coop_vfd(fd)) return dm_coop_ret(coop_vnet_recvfrom(dm_coop_node(), fd, data, size, 0, NULL, NULL));
    if (dm_net_enabled()) {
        if (dm_net_is_event(fd)) { uint64_t v = 0; int r = dm_net_eventfd_read(fd, &v); if (r) return r; if (data) memcpy(data, &v, size < sizeof v ? size : sizeof v); return (long)(size < sizeof v ? size : sizeof v); }
        return dm_net_recv(fd, data, size, 0, NULL, NULL);
    }
    return sk_fail();
}
long dm_sk_write(int fd, const void *data, unsigned long size) {
    if (dm_coop_vfd(fd)) return dm_coop_ret(coop_vnet_sendto(dm_coop_node(), fd, data, size, 0, NULL, 0));
    if (dm_net_enabled()) {
        if (dm_net_is_event(fd)) { uint64_t v = 0; if (size > sizeof v) { dm_sk_set_errno(22); return -1; } if (size) memcpy(&v, data, size); return dm_net_eventfd_write(fd, v) ? -1 : (long)size; }
        return dm_net_send(fd, data, size, 0, NULL, 0);
    }
    return sk_fail();
}
// Horizon msghdr (FreeBSD layout, 0x30 bytes): name +0x00, namelen +0x08, iov +0x10, iovlen +0x18, control +0x20, controllen +0x28, flags +0x2c.
// RecvMsg / SendMsg gather/scatter through one host buffer; no ancillary data is carried (a send with some fails with EOPNOTSUPP).
typedef struct { void *base; uint64_t len; } sk_iovec;
typedef struct { void *name; uint32_t namelen, pad0; sk_iovec *iov; int32_t iovlen, pad1; void *control; uint32_t controllen; int32_t flags; } sk_msghdr;
_Static_assert(sizeof(sk_msghdr) == 0x30 && offsetof(sk_msghdr, iov) == 0x10 && offsetof(sk_msghdr, controllen) == 0x28 && offsetof(sk_msghdr, flags) == 0x2c, "Horizon msghdr");
enum { SK_MSG_IOV_MAX = 1024, SK_MSG_MAX = 16 << 20, SK_MSG_TRUNC = 0x10, SK_EMSGSIZE = 40, SK_EOPNOTSUPP = 45 };
static int sk_datagram(int fd) { int type = 0; unsigned n = sizeof type; return !dm_sk_getopt(fd, 0xffff, 0x1008, &type, &n) && type == 2; }   // SO_TYPE
static long sk_msg_size(const sk_msghdr *m, int datagram) {
    if (!m) { dm_sk_set_errno(14); return -1; }
    if (m->iovlen < 0 || m->iovlen > SK_MSG_IOV_MAX || (m->iovlen && !m->iov)) { dm_sk_set_errno(22); return -1; }
    uint64_t total = 0;   // stops at SK_MSG_MAX + 1, whatever the lengths add up to
    for (int i = 0; i < m->iovlen; i++) {
        if (m->iov[i].len && !m->iov[i].base) { dm_sk_set_errno(14); return -1; }
        if (total <= SK_MSG_MAX) total = m->iov[i].len > SK_MSG_MAX - total ? SK_MSG_MAX + 1ull : total + m->iov[i].len;
    }
    if (total > SK_MSG_MAX) { if (datagram) { dm_sk_set_errno(SK_EMSGSIZE); return -1; } total = SK_MSG_MAX; }
    return (long)total;
}
long dm_sk_recvmsg(int s, void *msg, int f) {
    sk_msghdr *m = msg;
    int datagram = sk_datagram(s); long total = sk_msg_size(m, datagram); if (total < 0) return -1;
    uint8_t *buffer = malloc((size_t)total + 1); if (!buffer) { dm_sk_set_errno(12); return -1; }
    unsigned namelen = m->name ? m->namelen : 0;
    long got = dm_sk_recvfrom(s, buffer, (unsigned long)total + (unsigned long)datagram, f, m->name, m->name ? &namelen : NULL);
    if (got >= 0) {
        int cut = got > total; if (cut) got = total;
        long left = got;
        for (int i = 0; i < m->iovlen && left > 0; i++) {
            uint64_t n = m->iov[i].len < (uint64_t)left ? m->iov[i].len : (uint64_t)left;
            if (n) memcpy(m->iov[i].base, buffer + (got - left), n);
            left -= (long)n;
        }
        if (m->name) m->namelen = namelen;
        m->controllen = 0; m->flags = cut ? SK_MSG_TRUNC : 0;
    }
    free(buffer); return got;
}
long dm_sk_sendmsg(int s, const void *msg, int f) {
    const sk_msghdr *m = msg;
    long total = sk_msg_size(m, sk_datagram(s)); if (total < 0) return -1;
    if (m->control && m->controllen) { dm_sk_set_errno(SK_EOPNOTSUPP); return -1; }
    uint8_t *buffer = malloc(total ? (size_t)total : 1); if (!buffer) { dm_sk_set_errno(12); return -1; }
    long at = 0;
    for (int i = 0; i < m->iovlen && at < total; i++) {
        long n = m->iov[i].len < (uint64_t)(total - at) ? (long)m->iov[i].len : total - at;
        if (n) memcpy(buffer + at, m->iov[i].base, (size_t)n);
        at += n;
    }
    long sent = dm_sk_sendto(s, buffer, (unsigned long)total, f, m->name, m->name ? m->namelen : 0);
    free(buffer); return sent;
}
static void *sk_gethost(const char *name, uint32_t cancel_id) {
    if (dm_net_enabled()) return dm_net_gethostbyname(name, cancel_id);
    dm_sk_set_errno(SK_ENETDOWN); return NULL;
}

SKF("_ZN2nn6socket6SocketENS0_6FamilyENS0_4TypeENS0_8ProtocolE", h_sk_Socket, int a, int b, int c) { return dm_sk_socket(a, b, c); }
SKF("_ZN2nn6socket4BindEiPKNS0_8SockAddrEj", h_sk_Bind, int s, const void *a, unsigned n) { return dm_sk_bind(s, a, n); }
SKF("_ZN2nn6socket7ConnectEiPKNS0_8SockAddrEj", h_sk_Connect, int s, const void *a, unsigned n) { return dm_sk_connect(s, a, n); }
SKF("_ZN2nn6socket6ListenEii", h_sk_Listen, int s, int n) { return dm_sk_listen(s, n); }
SKF("_ZN2nn6socket6AcceptEiPNS0_8SockAddrEPj", h_sk_Accept, int s, void *a, unsigned *n) { return dm_sk_accept(s, a, n); }
SKF("_ZN2nn6socket5CloseEi", h_sk_Close, int s) { return dm_sk_close(s); }
SKF("_ZN2nn6socket11GetPeerNameEiPNS0_8SockAddrEPj", h_sk_GetPeerName, int s, void *a, unsigned *n) { return dm_sk_name(s, a, n, 1); }
SKF("_ZN2nn6socket11GetSockNameEiPNS0_8SockAddrEPj", h_sk_GetSockName, int s, void *a, unsigned *n) { return dm_sk_name(s, a, n, 0); }
SKF("_ZN2nn6socket10GetSockOptEiNS0_5LevelENS0_6OptionEPvPj", h_sk_GetSockOpt, int s, int l, int o, void *v, unsigned *n) { return dm_sk_getopt(s, l, o, v, n); }
SKF("_ZN2nn6socket10SetSockOptEiNS0_5LevelENS0_6OptionEPKvj", h_sk_SetSockOpt, int s, int l, int o, const void *v, unsigned n) { return dm_sk_setopt(s, l, o, v, n); }
SKF("_ZN2nn6socket5FcntlEiNS0_12FcntlCommandEz", h_sk_Fcntl, int s, int c, long a) { return dm_sk_fcntl(s, c, (int)a); }
// SDK 21 overloads Star Fox imports: plain sockaddr, the ShutdownMethod enum, Read / Write and a name lookup without options; SetAllocator keeps nothing, as no session is created
SKF("_ZN2nn6socket11GetPeerNameEiP8sockaddrPj", h_sk_GetPeerName21, int s, void *a, unsigned *n) { return dm_sk_name(s, a, n, 1); }
SKF("_ZN2nn6socket8ShutdownEiNS0_14ShutdownMethodE", h_sk_Shutdown21, int s, int how) { return dm_sk_shutdown(s, how); }
HLE_FORCE("_ZN2nn6socket4ReadEiPvm", "local UDP/EventFd (offline BSD service); network mode: host socket", long, h_sk_Read, int s, void *b, unsigned long n) { return dm_sk_read(s, b, n); }
HLE_FORCE("_ZN2nn6socket5WriteEiPKvm", "local UDP/EventFd (offline BSD service); network mode: host socket", long, h_sk_Write, int s, const void *b, unsigned long n) { return dm_sk_write(s, b, n); }
HLE_FORCE("_ZN2nn6socket16GetHostEntByNameEPKc", "name resolution: offline NULL; network mode literals / DNS in online mode", void *, h_sk_GetHostEnt21, const char *n) { return sk_gethost(n, 0); }
HLE_FORCE("_ZN2nn6socket12SetAllocatorEPNS_14MemoryResourceE", "socket library allocator; no session is created, ignored", void, h_sk_SetAlloc, void *r) { (void)r; }
SKF("_ZN2nn6socket4PollEPNS0_6PollFdEmi", h_sk_Poll, void *f, unsigned long n, int t) { return dm_sk_poll(f, n, t); }
// The C library's poll (SDK 21's nnmusl, Star Fox): it needs the socket state of the initialization cut above and fails with EFAULT without it, which the game's loop takes as fatal, so it goes
// to the host's Poll too
SKF("poll", h_libc_Poll, void *f, unsigned long n, int t) { return dm_sk_poll(f, n, t); }
SKF("_ZN2nn6socket6SelectEiPNS0_5FdSetES2_S2_PNS0_7TimeValE", h_sk_Select, int n, void *r, void *w, void *e, void *t) { return dm_sk_select(n, r, w, e, t); }
SKF("_ZN2nn6socket17ResolverGetOptionEPNS0_14ResolverOptionENS0_17ResolverOptionKeyE", h_sk_ResGet, void *o, int k) { (void)o; (void)k; return sk_fail(); }
SKF("_ZN2nn6socket17ResolverSetOptionERKNS0_14ResolverOptionE", h_sk_ResSet, const void *o) { (void)o; return sk_fail(); }
HLE_FORCE("_ZN2nn6socket4RecvEiPvmNS0_7MsgFlagE", "local UDP (offline BSD service); network mode: host socket", long, h_sk_Recv, int s, void *b, unsigned long n, int f) { return dm_sk_recvfrom(s, b, n, f, NULL, NULL); }
HLE_FORCE("_ZN2nn6socket8RecvFromEiPvmNS0_7MsgFlagEPNS0_8SockAddrEPj", "local UDP (offline BSD service); network mode: host socket", long, h_sk_RecvFrom, int s, void *b, unsigned long n, int f, void *a, unsigned *al) { return dm_sk_recvfrom(s, b, n, f, a, al); }
HLE_FORCE("_ZN2nn6socket4SendEiPKvmNS0_7MsgFlagE", "local UDP (offline BSD service); network mode: host socket", long, h_sk_Send, int s, const void *b, unsigned long n, int f) { return dm_sk_sendto(s, b, n, f, NULL, 0); }
HLE_FORCE("_ZN2nn6socket11GetAddrInfoEPKcS2_PKNS0_8AddrInfoEPPS3_", "name resolution: offline EAI_FAIL; network mode literals / DNS in online mode", int, h_sk_GetAddrInfo, const char *h, const char *s, const void *hint, void **res) {
    if (dm_net_enabled()) return dm_net_getaddrinfo(h, s, hint, res, DM_NET_AI_MODERN);
    (void)h; (void)s; (void)hint; if (res) *res = NULL; return 4;   // EAI_FAIL
}
HLE_FORCE("_ZN2nn6socket12FreeAddrInfoEPNS0_8AddrInfoE", "pairs with GetAddrInfo", void, h_sk_FreeAddrInfo, void *ai) { if (dm_net_enabled()) dm_net_freeaddrinfo(ai); }
HLE_FORCE("_ZN2nn6socket16GetHostEntByNameEPKcPKNS0_14ResolverOptionEm", "name resolution: offline NULL; network mode literals / DNS in online mode", void *, h_sk_GetHostEnt, const char *n, const void *o, unsigned long c) { (void)o; (void)c; return sk_gethost(n, 0); }
// The SDK's cancellable host lookup: active only under DM_NETWORK=online; offline and LAN keep ENETDOWN without creating a resolver job
HLE_FORCE("_ZN2nn6socket13GetHostByNameEPKc", "name resolution: offline NULL; network mode literals / DNS in online mode", void *, h_sk_GetHostByName, const char *n) { return sk_gethost(n, 0); }
HLE_FORCE("_ZN2nn6socket13GetHostByNameEPKci", "cancellable name resolution: offline NULL; online system DNS", void *, h_sk_GetHostCancel, const char *n, uint32_t id) {
    if (dm_net_online_enabled()) return sk_gethost(n, id);
    dm_sk_set_errno(dm_net_enabled() ? 100 : SK_ENETDOWN); return NULL;
}
HLE_FORCE("_ZN2nn6socket19RequestCancelHandleEv", "offline/LAN: 0 with ENETDOWN; online: a nonzero resolver cancel ID", uint32_t, h_sk_RequestCancel, void) {
    if (!dm_net_online_enabled()) { dm_sk_set_errno(dm_net_enabled() ? 100 : SK_ENETDOWN); return 0; }
    return dm_net_request_cancel_handle();
}
HLE_FORCE("_ZN2nn6socket6CancelEi", "offline/LAN: -1 with ENETDOWN; online: cancels lookups using the ID", int, h_sk_Cancel, uint32_t id) {
    if (dm_net_online_enabled()) return dm_net_cancel(id);
    dm_sk_set_errno(dm_net_enabled() ? 100 : SK_ENETDOWN); return -1;
}
HLE_FORCE("_ZN2nn6socket12GetLastErrorEv", "the game's errno in network mode; the host's copy offline", int, h_sk_GetLastError, void) { return dm_sk_errno(); }
// C interface
SKF("nnsocketSocket", h_nsk_Socket, int a, int b, int c) { return dm_sk_socket(a, b, c); }
SKF("nnsocketBind", h_nsk_Bind, int s, const void *a, unsigned n) { return dm_sk_bind(s, a, n); }
SKF("nnsocketConnect", h_nsk_Connect, int s, const void *a, unsigned n) { return dm_sk_connect(s, a, n); }
SKF("nnsocketClose", h_nsk_Close, int s) { return dm_sk_close(s); }
SKF("nnsocketGetPeerName", h_nsk_GetPeerName, int s, void *a, unsigned *n) { return dm_sk_name(s, a, n, 1); }
SKF("nnsocketGetSockName", h_nsk_GetSockName, int s, void *a, unsigned *n) { return dm_sk_name(s, a, n, 0); }
SKF("nnsocketGetSockOpt", h_nsk_GetSockOpt, int s, int l, int o, void *v, unsigned *n) { return dm_sk_getopt(s, l, o, v, n); }
SKF("nnsocketSetSockOpt", h_nsk_SetSockOpt, int s, int l, int o, const void *v, unsigned n) { return dm_sk_setopt(s, l, o, v, n); }
SKF("nnsocketFcntl", h_nsk_Fcntl, int s, int c, long a) { return dm_sk_fcntl(s, c, (int)a); }
SKF("nnsocketPoll", h_nsk_Poll, void *f, unsigned long n, int t) { return dm_sk_poll(f, n, t); }
SKF("nnsocketResolverGetOption", h_nsk_ResGet, void *o, int k) { (void)o; (void)k; return sk_fail(); }
SKF("nnsocketResolverSetOption", h_nsk_ResSet, const void *o) { (void)o; return sk_fail(); }
HLE_FORCE("nnsocketRecv", "local UDP (offline BSD service); network mode: host socket", long, h_nsk_Recv, int s, void *b, unsigned long n, int f) { return dm_sk_recvfrom(s, b, n, f, NULL, NULL); }
HLE_FORCE("nnsocketSend", "local UDP (offline BSD service); network mode: host socket", long, h_nsk_Send, int s, const void *b, unsigned long n, int f) { return dm_sk_sendto(s, b, n, f, NULL, 0); }
HLE_FORCE("nnsocketSendTo", "local UDP (offline BSD service); network mode: host socket", long, h_nsk_SendTo, int s, const void *b, unsigned long n, int f, const void *a, unsigned al) { return dm_sk_sendto(s, b, n, f, a, al); }
HLE_FORCE("nnsocketRecvFrom", "local UDP (offline BSD service); network mode: host socket", long, h_nsk_RecvFrom, int s, void *b, unsigned long n, int f, void *a, unsigned *al) { return dm_sk_recvfrom(s, b, n, f, a, al); }
HLE_FORCE("nnsocketGetHostByNameWithOptions", "name resolution: offline NULL; network mode literals / DNS in online mode", void *, h_nsk_GetHost, const char *n, const void *o, unsigned long c) { (void)o; (void)c; return sk_gethost(n, 0); }
HLE_FORCE("nnsocketGetHostByNameCancel", "cancellable name resolution: offline NULL; online system DNS", void *, h_nsk_GetHostCancel, const char *n, uint32_t id) {
    if (dm_net_online_enabled()) return sk_gethost(n, id);
    dm_sk_set_errno(dm_net_enabled() ? 100 : SK_ENETDOWN); return NULL;
}
HLE_FORCE("nnsocketRequestCancelHandle", "offline/LAN: 0 with ENETDOWN; online: a nonzero resolver cancel ID", uint32_t, h_nsk_RequestCancel, void) {
    if (!dm_net_online_enabled()) { dm_sk_set_errno(dm_net_enabled() ? 100 : SK_ENETDOWN); return 0; }
    return dm_net_request_cancel_handle();
}
HLE_FORCE("nnsocketCancel", "offline/LAN: -1 with ENETDOWN; online: cancels lookups using the ID", int, h_nsk_Cancel, uint32_t id) {
    if (dm_net_online_enabled()) return dm_net_cancel(id);
    dm_sk_set_errno(dm_net_enabled() ? 100 : SK_ENETDOWN); return -1;
}
HLE_FORCE("nnsocketRead", "local UDP/EventFd (offline BSD service); network mode: host socket", long, h_nsk_Read, int s, void *b, unsigned long n) { return dm_sk_read(s, b, n); }
HLE_FORCE("nnsocketWrite", "local UDP/EventFd (offline BSD service); network mode: host socket", long, h_nsk_Write, int s, const void *b, unsigned long n) { return dm_sk_write(s, b, n); }
HLE_FORCE("nnsocketGetLastErrno", "the game's errno in network mode, as GetLastErrno reads it; the host's copy offline", int, h_nsk_GetErrno, void) { return dm_sk_errno(); }
HLE_FORCE("nnsocketSetLastErrno", "the host's copy, and the game's errno in network mode", void, h_nsk_SetErrno, int e) { dm_sk_set_errno(e); }

// ---------- ssl: offline, Initialize and a context's Create / Destroy succeed, everything else that contacts the service fails ----------
// A context is a session of the local ssl service, so on Horizon Create works with no network and only a connection needs one; DRAGON QUEST BUILDERS 2 ends its startup when Create fails (main+0x861260).
// Not cut: Context / Connection construction and destruction, Context::GetContextId (only read and write game objects).
#define SSF(m, cname, ...) HLE_FORCE(m, "ssl service (cut): fails", Result, cname, __VA_ARGS__)
HLE_FORCE("_ZN2nn3ssl10InitializeEv", "same as nnsslInitialize: succeeds, creates no session (cut)", Result, h_ssl_InitCpp, void) { return RES_OK; }
HLE_FORCE("_ZN2nn3ssl8FinalizeEv", "pairs with Initialize (cut)", Result, h_ssl_FinCpp, void) { return RES_OK; }
HLE_FORCE("_ZN2nn3ssl7Context6CreateENS1_10SslVersionE", "a session of the local ssl service: succeeds offline, connects to nothing (cut)", Result, h_ssl_CtxCreate, void *self, int v) { (void)self; (void)v; return RES_OK; }
HLE_FORCE("_ZN2nn3ssl7Context7DestroyEv", "pairs with Create (cut)", Result, h_ssl_CtxDestroy, void *self) { (void)self; return RES_OK; }
SSF("_ZN2nn3ssl7Context19RegisterInternalPkiEPmNS1_11InternalPkiE", h_ssl_CtxRegPki, void *self, uint64_t *id, int p) { (void)self; (void)id; (void)p; return RES_FAIL; }
SSF("_ZN2nn3ssl7Context9RemovePkiEm", h_ssl_CtxRemovePki, void *self, uint64_t id) { (void)self; (void)id; return RES_FAIL; }
SSF("_ZN2nn3ssl14BuiltInManager28GetBuiltInCertificateBufSizeEPjPNS0_15CaCertificateIdEj", h_ssl_BiBufSize, uint32_t *o, void *ids, unsigned n) { (void)ids; (void)n; if (o) *o = 0; return RES_FAIL; }
SSF("_ZN2nn3ssl14BuiltInManager22GetBuiltInCertificatesEPPNS1_22BuiltInCertificateInfoEPhjPNS0_15CaCertificateIdEj", h_ssl_BiCerts, void **o, uint8_t *b, unsigned bs, void *ids, unsigned n) { (void)o; (void)b; (void)bs; (void)ids; (void)n; return RES_FAIL; }
SSF("_ZN2nn3ssl10Connection6CreateEPNS0_7ContextE", h_ssl_CnCreate, void *self, void *ctx) { (void)self; (void)ctx; return RES_FAIL; }
SSF("_ZN2nn3ssl10Connection7DestroyEv", h_ssl_CnDestroy, void *self) { (void)self; return RES_FAIL; }
SSF("_ZN2nn3ssl10Connection11DoHandshakeEv", h_ssl_CnHandshake, void *self) { (void)self; return RES_FAIL; }
SSF("_ZN2nn3ssl10Connection11SetHostNameEPKcj", h_ssl_CnHost, void *self, const char *h, unsigned n) { (void)self; (void)h; (void)n; return RES_FAIL; }
SSF("_ZN2nn3ssl10Connection9SetIoModeENS1_6IoModeE", h_ssl_CnIoMode, void *self, int m) { (void)self; (void)m; return RES_FAIL; }
SSF("_ZN2nn3ssl10Connection19SetSessionCacheModeENS1_16SessionCacheModeE", h_ssl_CnCache, void *self, int m) { (void)self; (void)m; return RES_FAIL; }
SSF("_ZN2nn3ssl10Connection19SetSocketDescriptorEi", h_ssl_CnSock, void *self, int s) { (void)self; (void)s; return RES_FAIL; }
SSF("_ZN2nn3ssl10Connection12GetLastErrorEPNS_6ResultE", h_ssl_CnLastErr, void *self, uint32_t *r) { (void)self; if (r) *r = RES_FAIL; return RES_FAIL; }
SSF("_ZN2nn3ssl10Connection18GetVerifyCertErrorEPNS_6ResultE", h_ssl_CnVerifyErr, void *self, uint32_t *r) { (void)self; if (r) *r = RES_FAIL; return RES_FAIL; }
SSF("_ZN2nn3ssl10Connection4PeekEPcPij", h_ssl_CnPeek, void *self, char *b, int *o, unsigned n) { (void)self; (void)b; (void)n; if (o) *o = 0; return RES_FAIL; }
SSF("_ZN2nn3ssl10Connection4PollEPNS1_9PollEventES3_j", h_ssl_CnPoll, void *self, void *o, void *i, unsigned t) { (void)self; (void)o; (void)i; (void)t; return RES_FAIL; }
HLE_FORCE("_ZN2nn3ssl10Connection4ReadEPcj", "ssl service (cut): read returns -1", int, h_ssl_CnRead, void *self, char *b, unsigned n) { (void)self; (void)b; (void)n; return -1; }
HLE_FORCE("_ZN2nn3ssl10Connection5WriteEPKcj", "ssl service (cut): write returns -1", int, h_ssl_CnWrite, void *self, const char *b, unsigned n) { (void)self; (void)b; (void)n; return -1; }
// C interface: all return nnResult
#define SSC(m, cname) HLE_FORCE(m, "ssl service (cut): fails", Result, cname, void) { return RES_FAIL; }
SSC("nnsslConnectionCreate", h_nssl_Create) SSC("nnsslConnectionDestroy", h_nssl_Destroy)
SSC("nnsslConnectionDoHandshakeWithCertBuffer", h_nssl_Handshake) SSC("nnsslConnectionGetConnectionId", h_nssl_GetId)
SSC("nnsslConnectionGetNextAlpnProto", h_nssl_GetAlpn) SSC("nnsslConnectionGetVerifyCertError", h_nssl_VerifyErr)
SSC("nnsslConnectionPeek", h_nssl_Peek) SSC("nnsslConnectionPending", h_nssl_Pending) SSC("nnsslConnectionRead", h_nssl_Read)
SSC("nnsslConnectionSetHostName", h_nssl_SetHost) SSC("nnsslConnectionSetIoMode", h_nssl_SetIo)
SSC("nnsslConnectionSetNextAlpnProto", h_nssl_SetAlpn) SSC("nnsslConnectionSetOption", h_nssl_SetOpt)
SSC("nnsslConnectionSetSessionCacheMode", h_nssl_SetCache) SSC("nnsslConnectionSetSocketDescriptor", h_nssl_SetSock)
SSC("nnsslConnectionSetVerifyOption", h_nssl_SetVerify) SSC("nnsslConnectionWrite", h_nssl_Write)
SSC("nnsslContextDestroy", h_nssl_CtxDestroy) SSC("nnsslContextGetContextId", h_nssl_CtxGetId)

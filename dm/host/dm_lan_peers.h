// Local LAN peers and interfaces for DM_NETWORK=lan on Android/Linux (the counterpart of lan_discovery.m on Apple platforms).
//
// Peers come from DM_LAN_PEERS (comma, semicolon or space separated IPv4 addresses): other Android/Asterwake devices, a PC (mkw-recomp),
// a Mac (NXNative) or a Switch/Switch 2 on the same Wi-Fi/Ethernet, and Tailscale peers (100.64.0.0/10) for remote play. Local LAN
// discovery is the game's own UDP broadcast (plus unicast fanout in hle_net_backend.c); no mDNS/HTTP service is needed here.
// Explicit peers are accepted on whatever interface the routing table uses to reach them (LAN or VPN/Tailscale).
#pragma once
#include <stddef.h>
#include <stdint.h>
#include "net_socket.h"

void dm_lan_discovery_start(void);
int dm_lan_wifi_ipconfig(uint32_t *address, uint32_t *mask);
unsigned dm_lan_peer_interface(uint32_t network_order_addr);
size_t dm_lan_peer_addresses(uint32_t *out, size_t capacity);
const dm_lan_hooks_t *dm_lan_hooks(void);

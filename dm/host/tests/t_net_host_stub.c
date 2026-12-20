// Host services hle_net_backend.c calls that standalone socket tests do not link (crash.c, hle_thread.c).
#include <stddef.h>
#include <stdatomic.h>
__thread _Atomic int dm_host_work;
void dm_guest_write_prepare(void *addr, size_t len) { (void)addr; (void)len; }

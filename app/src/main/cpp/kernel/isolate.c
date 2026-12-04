/*
 * Shield OS - channel with a program that runs isolated, in a process of its own that reaches nothing.
 * Everything it wants is a message on this channel, answered by the Shield OS process that started it.
 */
#include "kinternal.h"
#include <errno.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>

int sys_isolate_start(void) {
    int slot = 0, h = hal_isolate_start(&slot), r;
    kfile_t *f;
    if (h < 0) return h;
    f = kfile_new(KF_ISOLATE);
    f->flags = K_O_RDWR;
    f->hfd = h;
    f->pos = slot;
    r = fd_install(proc_self(), f);
    if (r < 0) kfile_unref(f);
    return r;
}

void isolate_close(kfile_t *f) {
    close((int)f->hfd);
    hal_isolate_stop((int)f->pos);
}

/* waits without ignoring signals */
static int ready(kfile_t *f, short what) {
    for (;;) {
        struct pollfd p = {(int)f->hfd, what, 0};
        int r;
        if (proc_interrupted()) return -EINTR;
        r = poll(&p, 1, 100);
        if (r > 0) return 0;
        if (r < 0 && errno != EINTR) return -errno;
    }
}

ssize_t isolate_read(kfile_t *f, void *buf, size_t n) {
    int r = ready(f, POLLIN);
    ssize_t k;
    if (r < 0) return r;
    k = read((int)f->hfd, buf, n);
    return k < 0 ? (errno == ECONNRESET ? 0 : -errno) : k;
}

ssize_t isolate_write(kfile_t *f, const void *buf, size_t n) {
    size_t done = 0;
    while (done < n) {
        int r = ready(f, POLLOUT);
        ssize_t k;
        if (r < 0) return r;
        k = send((int)f->hfd, (const char *)buf + done, n - done, MSG_NOSIGNAL | MSG_DONTWAIT);
        if (k < 0 && errno != EAGAIN && errno != EINTR) return -errno;
        if (k > 0) done += (size_t)k;
    }
    return (ssize_t)n;
}

/* ---------- more than one thread in the same process ---------- */

void *sys_thread_self(void) { return proc_current(); }
void sys_thread_enter(void *proc) { proc_set_current((kproc_t *)proc); }

/* does the package of this program have the permission? Programs outside packages are run by the person */
int sys_has_perm(const char *perm) {
    kproc_t *p = proc_self();
    return !p->pkg[0] || security_pkg_has_perm(p->pkg, perm);
}

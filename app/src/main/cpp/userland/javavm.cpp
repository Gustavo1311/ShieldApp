// Shield OS - runs programs written in Java, made with "shield build".
//
// The code runs in an isolated Android process that reaches nothing. It sends requests through a
// channel and this process, with the identity of the person and of the package, answers them under
// the rules of the kernel. The program may come from anyone: nothing in a request is trusted.
#include "appwin.h"
#include "channel.h"
#include "ulib.h"
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <thread>

using channel::put;
using channel::take;

namespace {

// Same numbers as shield/Link.java. Only add at the end.
enum Op : uint8_t { OUT = 1, IN, FRAME, PICTURE, EXIT, READ, WRITE, LIST, REMOVE, MKDIR, RENAME, STAT, FETCH, VIBRATE, LOCATION, BATTERY, SENSOR, NOTICE };

const size_t MAX_MESSAGE = 16u << 20;
const int MAX_WAITING = 16;

class Program {
public:
    int fd = -1, status = 0;
    int64_t win = 0;
    bool window = false;
    std::string data;         // private folder of the program
    std::string permissions;  // what the program declared

    int run() {
        void *self = sys_thread_self();
        std::thread events;
        if (window) events = std::thread([this, self] {
            sys_thread_enter(self);
            std::string e, m;
            for (int r; !over && (r = appwin::next(win, 200, e)) >= 0;)
                if (r && !send(0, 0, e)) break;
        });
        std::string head, m;
        while (read(4, head)) {
            size_t n = 0;
            for (int i = 0; i < 4; i++) n |= (size_t)(unsigned char)head[(size_t)i] << (8 * i);
            if (n < 5 || n > MAX_MESSAGE || !read(n, m)) break;
            uint32_t id = 0;
            for (int i = 0; i < 4; i++) id |= (uint32_t)(unsigned char)m[(size_t)i] << (8 * i);
            Op op = (Op)m[4];
            std::vector<std::string> a;
            size_t at = 5;
            for (std::string x; a.size() < 4 && take(m, at, x);) a.push_back(x);
            a.resize(4);
            if (op == EXIT) {
                status = atoi(a[0].c_str()) & 255;
                ended = true;
                break;
            }
            if (op == IN || op == FETCH || op == LOCATION || op == SENSOR) {  // these may take long
                if (waiting >= MAX_WAITING) {
                    send(id, -EAGAIN, "");
                    continue;
                }
                waiting++;
                std::thread([this, self, id, op, a] {
                    sys_thread_enter(self);
                    answer(id, op, a);
                    sys_thread_enter(nullptr);
                    waiting--;
                }).detach();
            } else answer(id, op, a);
        }
        bool stopped = sys_interrupted();
        over = true;
        if (!ended && !stopped && !window) u::err("%s\n", u::tr("O Android encerrou o programa. Talvez ele tenha usado memória demais."));
        if (waiting) sys_kill(sys_getpid(), K_SIGTERM);  // wakes up whoever is still waiting
        while (waiting) std::this_thread::sleep_for(std::chrono::milliseconds(5));
        if (events.joinable()) events.join();
        if (stopped) return 130;
        return ended ? status : 1;
    }

private:
    bool ended = false;
    std::atomic<bool> over{false};
    std::atomic<int> waiting{0};
    std::mutex out;

    bool read(size_t n, std::string &s) {
        s.resize(n);
        for (size_t at = 0; at < n;) {
            ssize_t r = sys_read(fd, &s[at], n - at);
            if (r <= 0) return false;
            at += (size_t)r;
        }
        return true;
    }

    bool send(uint32_t id, int st, const std::string &d) {
        std::string m;
        for (uint32_t v : {(uint32_t)d.size() + 8, id, (uint32_t)st})
            for (int i = 0; i < 4; i++) m += (char)(v >> (8 * i) & 255);
        m += d;
        std::lock_guard<std::mutex> g(out);
        return sys_write(fd, m.data(), m.size()) == (ssize_t)m.size();
    }

    void answer(uint32_t id, Op op, const std::vector<std::string> &a) {
        std::string d;
        int r = work(op, a, d);
        send(id, r < 0 ? r : 0, r < 0 ? "" : d);
    }

    bool may(const char *perm) { return ("," + permissions + ",").find(std::string(",") + perm + ",") != std::string::npos && sys_has_perm(perm); }

    // Private files: names inside the folder of the program. Files of the person ("/..."): need the
    // permission, and never include the vault or hidden folders, where keys and settings live.
    int resolve(const std::string &p, std::string &abs) {
        if (p.empty() || p.size() > 900 || p.find('\0') != std::string::npos) return -EINVAL;
        bool own = p[0] != '/';
        std::string home = u::home();
        abs = own ? data + "/files" : "";
        size_t parts = 0;
        for (auto &part : u::split(p, '/')) {
            if (part == "." || part == "..") return -EINVAL;
            abs += "/" + part;
            if (!own && part[0] == '.') return -EACCES;
            parts++;
        }
        if (own) return parts ? 0 : -EINVAL;
        if (!may("files")) return -EACCES;
        std::string in = abs + "/";
        if (!u::starts_with(in, home + "/") || u::starts_with(in, home + "/Vault/")) return -EACCES;
        return 0;
    }

    int work(Op op, const std::vector<std::string> &a, std::string &d) {
        std::string p, q;
        int r;
        switch (op) {
        case OUT: {
            if (!window) return (int)sys_write(a[0] == "2" ? 2 : 1, a[1].data(), a[1].size());
            if ((logged += a[1].size()) > (1u << 20)) return 0;
            return u::write_file(data + "/log", a[1], true, 0600);
        }
        case IN: {
            char b[4096];
            ssize_t n = sys_read(0, b, sizeof b);
            if (n > 0) d.assign(b, (size_t)n);
            return n < 0 ? (int)n : 0;
        }
        case FRAME:
            if (window) appwin::post(win, a[0]);
            return 0;
        case PICTURE: return window && appwin::add_picture(win, atoi(a[0].c_str()), a[1]) ? 0 : -ENOSPC;
        case READ: {
            kstat_t st;
            if ((r = resolve(a[0], p)) < 0 || (r = sys_stat(p.c_str(), &st)) < 0) return r;
            return st.type != KT_REG ? -EISDIR : st.size > MAX_MESSAGE ? -EFBIG : u::read_file(p, d);
        }
        case WRITE:
            if ((r = resolve(a[0], p)) < 0) return r;
            if (a[0][0] != '/' && (r = u::mkdir_p(u::dirname(p), 0700)) < 0) return r;
            return u::write_file(p, a[1], a[2] == "a", a[0][0] == '/' ? 0644 : 0600);
        case LIST: {
            std::vector<kdirent_t> ents;
            if (a[0].empty()) p = data + "/files";
            else if ((r = resolve(a[0], p)) < 0) return r;
            if (a[0].empty() && !u::exists(p)) return 0;
            if ((r = u::list_dir(p, ents)) < 0) return r;
            for (auto &e : ents)
                if (a[0][0] != '/' || e.name[0] != '.') put(d, std::string(e.name) + (e.type == KT_DIR ? "/" : ""));
            return 0;
        }
        case REMOVE:
            if ((r = resolve(a[0], p)) < 0) return r;
            return u::is_dir(p) ? sys_rmdir(p.c_str()) : sys_unlink(p.c_str());
        case MKDIR: return (r = resolve(a[0], p)) < 0 ? r : u::mkdir_p(p, a[0][0] == '/' ? 0755 : 0700);
        case RENAME: return (r = resolve(a[0], p)) < 0 || (r = resolve(a[1], q)) < 0 ? r : sys_rename(p.c_str(), q.c_str());
        case STAT: {
            kstat_t st;
            if ((r = resolve(a[0], p)) < 0 || (r = sys_stat(p.c_str(), &st)) < 0) return r;
            d = u::fmt("%d %llu %lld", st.type == KT_DIR, (unsigned long long)st.size, (long long)st.mtime);
            return 0;
        }
        case FETCH: {
            if (!may("net")) return -EACCES;
            for (auto &s : {a[0], a[1]})  // an address or a type, not a place to hide other headers
                for (unsigned char c : s)
                    if (c < 33 || c > 126) return -EINVAL;
            char *o = nullptr;
            size_t n = 0;
            r = a[1].empty() ? sys_net_fetch(a[0].c_str(), &o, &n) : sys_net_send(a[0].c_str(), a[1].c_str(), a[2].data(), a[2].size(), &o, &n);
            if (r < 0) return r;
            d.assign(o ? o : "", n);
            free(o);
            return 0;
        }
        case VIBRATE: return may("vibrator") ? u::write_file("/dev/vibrator", std::to_string(std::min(5000, std::max(1, atoi(a[0].c_str()))))) : -EACCES;
        case LOCATION: return may("location") ? u::read_file("/dev/location", d) : -EACCES;
        case SENSOR:
            for (auto s : {"accel", "gyro", "light", "magnetic"})
                if (a[0] == s) return may("sensors") ? u::read_file(std::string("/dev/sensors/") + s, d) : -EACCES;
            return -EINVAL;
        case BATTERY: return u::read_file("/sys/class/power_supply/battery/capacity", d);
        case NOTICE: {
            int64_t now = sys_uptime();
            if (now - noticed < 3000) return -EAGAIN;  // a program cannot cover the screen with messages
            noticed = now;
            return sys_notice(a[0].substr(0, 300).c_str());
        }
        case EXIT: break;
        }
        return -ENOSYS;
    }

    size_t logged = 0;
    int64_t noticed = -3000;
};

}  // namespace

// The file: "#!native javavm\n", settings, code and a zip with the other files.
// Started by the window system with the window number, or in the Terminal with the arguments of the person.
int cmd_javavm(int argc, char **argv) {
    char exe[SHIELD_PATH_MAX], pkg[64];
    sys_exe(exe, sizeof exe, pkg, sizeof pkg);
    std::string raw, meta, code, files, hello, args;
    int r = u::read_file(exe, raw);
    size_t at = raw.find('\n') + 1;
    if (r < 0 || !take(raw, at, meta) || !take(raw, at, code) || !take(raw, at, files)) {
        u::err("%s: %s\n", u::basename(exe).c_str(), r < 0 ? u::strerr(r).c_str() : u::tr("programa incompleto. Compile de novo."));
        return 1;
    }
    auto get = [&](const std::string &k) {
        for (auto &l : u::split(meta, '\n'))
            if (u::starts_with(l, k + "=")) return l.substr(k.size() + 1);
        return std::string();
    };
    Program p;
    std::string main = get("main"), first = argc > 1 ? argv[1] : "";
    bool service = first == "--service" && !get("service").empty();
    p.permissions = get("permissions");
    p.data = u::home() + "/.appdata/" + (*pkg ? pkg : "test-" + u::sha256_hex(exe).substr(0, 12));
    if (service) main = get("service");
    else if (first == "--log" && get("kind") == "window") {  // "shield log": what the program printed
        std::string log;
        u::read_file(p.data + "/log", log);
        u::write_str(1, log);
        return 0;
    }
    else if (get("kind") == "window") {
        p.win = strtoll(first.c_str(), nullptr, 10);
        if (!appwin::attach(p.win)) {
            r = sys_open_window(exe);
            if (r < 0) u::err("Este aplicativo precisa da interface gráfica.\n");
            return r < 0;
        }
        p.window = true;
    }
    if (p.window) {
        u::mkdir_p(p.data, 0700);
        u::write_file(p.data + "/log", "", false, 0600);
    }
    auto fail = [&](const std::string &why) {
        if (p.window) {  // last frame: explains why the program stopped
            std::string f;
            for (auto &s : {std::string("0"), get("name"), std::string("1"), std::string(), std::string("error"), std::string("-1"), why, std::string()}) f += s + '\0';
            appwin::post(p.win, f);
            appwin::finish(p.win);
        } else u::err("%s: %s\n", u::basename(exe).c_str(), why.c_str());
        return 1;
    };
    if (service && !sys_has_perm("background")) return fail(u::strerr(-EACCES));
    p.fd = sys_isolate_start();
    if (p.fd < 0) return fail(p.fd == -EAGAIN ? u::tr("há programas demais abertos. Feche um e tente de novo.") : u::strerr(p.fd));
    put(hello, "shield.Start");
    put(hello, code);
    put(hello, files);
    for (auto &s : {main, get("name"), std::string(u::locale()), u::username(sys_getuid()), u::home(), u::cwd(), std::string(p.window ? "1" : "0")}) put(hello, s);
    int from = p.window || service ? argc : 1;
    put(hello, std::to_string(argc - from));
    for (int i = from; i < argc; i++) put(hello, argv[i]);
    if (sys_write(p.fd, hello.data(), hello.size()) < 0) return fail(u::tr("o programa não abriu"));
    int st = p.run();
    if (p.window) appwin::finish(p.win);
    return st;
}

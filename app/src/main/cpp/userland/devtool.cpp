// Shield OS - runs developer tools that come in signed packages (the Java compiler).
// The tool is Java code downloaded with its package, which runs isolated. It receives the arguments
// and the files of the project, and answers with a message and the files to write.
#include "channel.h"
#include "ulib.h"
#include "spi_format.h"
#include <cstdlib>
#include <functional>
#include <cstring>

namespace {

using channel::put;
using channel::take;

// breaks long lines between words; lines of code (which start with spaces) stay as they are
std::string wrap(const std::string &text, int width) {
    std::string o;
    for (auto &l : u::split(text, '\n', false)) {
        if (!o.empty()) o += '\n';
        int col = 0, at = 0;  // column of the last space, and where it is in "o"
        size_t space = 0;
        for (size_t i = 0; i < l.size(); i++) {
            if (l[i] == '\033') {  // colors take no room
                while (i < l.size() && l[i] != 'm') o += l[i++];
                o += 'm';
                continue;
            }
            if (((unsigned char)l[i] & 0xc0) != 0x80) col++;
            if (l[i] == ' ') space = o.size(), at = col;
            if (col > width && space && l.compare(0, 2, "  ")) {
                if (space == o.size()) {
                    o += '\n';
                    col = 0;
                    space = 0;
                    continue;
                }
                o[space] = '\n';
                col -= at;
                space = 0;
            }
            o += l[i];
        }
    }
    return o;
}

}  // namespace

int cmd_devtool(int argc, char **argv) {
    char exe[SHIELD_PATH_MAX], pkg[64], key[65] = "";
    std::string dex, sig, zip, req, res;
    uint8_t pk[32], s[64], msg[64];
    sys_exe(exe, sizeof exe, pkg, sizeof pkg);
    std::string base = exe, tag = "tool:" + u::basename(base);
    if (u::read_file(base + ".dex", dex) < 0 || u::read_file(base + ".sig", sig) < 0 || u::read_file(base + ".zip", zip) < 0) {
        bool old = u::basename(base) == "shield-compiler";
        if (old) u::err("O Shield Compiler foi trocado pelo Java. Use: spi install shield-tools, e depois: shield build\n");
        else u::err("%s: ferramenta incompleta. Instale o pacote de novo.\n", u::basename(base).c_str());
        return 1;
    }
    sha256(tag.data(), tag.size(), msg);
    sha256((dex + zip).data(), dex.size() + zip.size(), msg + 32);
    if (sys_app_key(key) < 0 || !spi::from_hex(key, pk, 32) || !spi::from_hex(u::trim(sig), s, 64) || ed25519_verify(s, msg, 64, pk) != 0) {
        sys_audit("tool.reject", base.c_str());
        u::err("%s: recusado, a assinatura não confere.\n", u::basename(base).c_str());
        return 1;
    }
    put(req, u::locale());
    put(req, u::username(sys_getuid()));
    put(req, std::to_string(argc - 1));
    for (int i = 1; i < argc; i++) put(req, argv[i]);
    size_t total = 0;
    std::function<void(const std::string &, int)> add = [&](const std::string &path, int depth) {
        std::string d;
        kstat_t st;
        if (depth > 12 || total > (8u << 20) || sys_stat(path.c_str(), &st) < 0) return;
        if (st.type == KT_DIR) {
            std::vector<kdirent_t> ents;
            u::list_dir(path, ents);
            for (auto &e : ents)
                if (e.name[0] != '.' && (depth || strcmp(e.name, "build"))) add(path == "." ? e.name : u::join(path, e.name), depth + 1);
        } else if (st.type == KT_REG && st.size <= (4u << 20) && u::read_file(path, d) == 0) {
            total += d.size();
            put(req, path);
            put(req, d);
        }
    };
    // build <project folder>, or run <file>
    if (argc > 2) add(argv[2], 0);
    std::string hello;
    for (auto &x : {std::string("Compiler"), dex, zip}) put(hello, x);
    put(hello, req);
    int fd = sys_isolate_start(), r = fd;
    if (fd >= 0) r = (int)sys_write(fd, hello.data(), hello.size());
    if (r >= 0) r = u::read_fd_all(fd, res);
    if (fd >= 0) sys_close(fd);
    if (r < 0 || res.empty()) {
        u::err("%s: %s\n", u::basename(base).c_str(), r == -EINTR ? u::tr("interrompido") : r < 0 ? u::strerr(r).c_str() : u::tr("o Android encerrou o compilador. Feche outros programas e tente de novo."));
        return 1;
    }
    size_t i = 0;
    std::string status, text, path, mode, data;
    if (!take(res, i, status) || !take(res, i, text)) return 1;
    while (take(res, i, path) && take(res, i, mode) && take(res, i, data)) {
        uint32_t m = mode == "x" ? 0755 : 0644;
        r = u::mkdir_p(u::dirname(path));
        if (r >= 0) r = u::write_file(path, data, false, m);
        if (r >= 0) r = sys_chmod(path.c_str(), m);
        if (r < 0) {
            u::err("%s: %s\n", path.c_str(), u::strerr(r).c_str());
            return 1;
        }
    }
    int size[2] = {0, 0};
    if (sys_ioctl(1, K_IOC_WINSZ, size) >= 0 && size[0] > 20) text = wrap(text, size[0]);
    u::write_str(1, text);
    return atoi(status.c_str());
}

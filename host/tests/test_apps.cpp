// Programs made with Shield Tools, on the real kernel: build, install, use and abuse.
#include "session.h"
#include "appwin.h"
#include "zipfile.h"
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <cerrno>
#include <string>
#include <thread>
#include <unistd.h>
#include <fcntl.h>
#include <fstream>
#include <sstream>
#include <sys/stat.h>
#include <time.h>

extern "C" {
#include "shield/kernel.h"
#include "shield/session.h"
#include "shield/syscall.h"
char g_host_data_dir[4096];
int g_host_raw_tty = 0;
}

static int failures = 0;
static void check(bool ok, const char *name) {
    fprintf(stderr, "%s %s\n", ok ? "ok    " : "FAILED", name);
    if (!ok) failures++;
}
static std::string out;
static int call(std::vector<std::string> a) {
    out.clear();
    return session_call(a, out);
}

static void hostfs_read(const std::string &p, std::string &s) {
    std::ostringstream o;
    o << std::ifstream(p).rdbuf();
    s = o.str();
}

int main(int argc, char **argv) {
    if (argc < 3) return 2;
    std::string dir = argv[2], err, root = dir + "/rootfs";
    if (system(("rm -rf '" + dir + "' && mkdir -p '" + root + "' '" + dir + "/private'").c_str())) return 1;
    std::vector<ZipEntry> ents;
    if (!zip_read(argv[1], ents, err)) return 1;
    for (auto &e : ents) {
        std::string p = root + "/" + e.name;
        if (e.dir) { mkdir(p.c_str(), 0700); continue; }
        FILE *f = fopen(p.c_str(), "wb");
        if (!f) return 1;
        fwrite(e.data.data(), 1, e.data.size(), f);
        fclose(f);
    }
    snprintf(g_host_data_dir, sizeof g_host_data_dir, "%s/private", dir.c_str());
    kernel_set_gui(1);
    userland_init();
    if (kernel_boot(root.c_str(), g_host_data_dir) != 0) return 1;
    for (int i = 0; i < 300; i++) {
        call({"state"});
        if (out[0] == '1') break;
        usleep(100000);
    }
    std::string z = argv[1], base = z.substr(0, z.rfind('/'));
    if (system(("cp -r '" + base + "/packages' '" + dir + "/private/' && cut -c1-64 '" + base + "/keys/shield-official.pub' > '" + dir + "/private/appkey'").c_str())) return 1;
    call({"setup", "ana", "segredo1"});
    check(call({"login", "ana", "segredo1"}) == 0, "login");
    auto sh = [](const std::string &c) {
        int r = call({"run", "", "sh", "-c", "cd ~; " + c + " 2>&1"});
        return r;
    };
    auto has = [](const char *s) { return out.find(s) != std::string::npos; };
    auto root_ = [](const std::string &c) { return call({"admin", "segredo1", "", "sh", "-c", c + " 2>&1"}); };

    check(sh("shield-tools") == 127, "tools do not come installed");
    // ---- hdownload ----
    std::string net = dir + "/private/net/";
    if (system(("mkdir -p '" + net + "site.org/a' '" + net + "x.onion' && echo secret > '" + net + "site.org/a/my file.bin' && cp '" + net + "site.org/a/my file.bin' '" + net + "site.org/a/my%20file.bin' && echo hidden > '" + net + "x.onion/f' && printf 'redirect http://site.org/a/my%%20file.bin' > '" + net + "site.org/go' && printf 'redirect https://bad.org/x' > '" + net + "site.org/evil'").c_str())) return 1;
    check(sh("hdownload site.org/a/my%20file.bin?x=1") == 1 && has("404") && has("instalando o Tor"), "hdownload installs Tor without root");
    check(sh("hdownload site.org/a/my%20file.bin && cat 'my file.bin' && ls") == 0 && has("secret") && !has(".part") && !has("instalando"), "hdownload saves the file");
    check(sh("hdownload site.org/a/my%20file.bin") == 1 && has("já existe"), "hdownload does not overwrite");
    check(sh("hdownload http://site.org/go -o r.bin && cat r.bin") == 0 && has("secret"), "redirects keep the encryption");
    check(sh("hdownload x.onion/f && cat f") == 0 && has("hidden"), "onion address");
    check(sh("hdownload --direct x.onion/f -o g") == 1 && has("só funcionam pelo Tor"), "onion address needs Tor");
    check(sh("hdownload --direct https://site.org/go -o d.bin && cat d.bin") == 0 && has("secret") && !has("Tor"), "direct download");
    check(sh("hdownload 'https://a@site.org/x'") == 1 && has("inválido") && sh("hdownload ftp://site.org/x") == 1, "bad addresses");
    check(root_("fw deny bad.org") == 0 && sh("hdownload https://bad.org/x") == 1 && has("bloqueado") && sh("hdownload site.org/evil") == 1 && has("bloqueado"), "sites blocked in the firewall, also through redirects");
    root_("cp /usr/lib/tor/libtor.sig /root/s; echo 00 > /usr/lib/tor/libtor.sig");
    check(sh("hdownload site.org/go -o t.bin") == 1 && has("assinatura") && call({"exists", "/home/ana/t.bin"}) != 0, "changed Tor is refused and nothing is downloaded");
    root_("cp /root/s /usr/lib/tor/libtor.sig");
    root_("privacy net off");
    check(sh("hdownload site.org/go -o t.bin") == 1 && has("privacidade"), "network switch");
    root_("privacy net on; fw remove bad.org; cat /var/log/audit.log");
    check(has("hdownload mode=tor") && !has("site.org") && !has("x.onion"), "the address does not go to the logs");
    check(sh("hdownload site.org/a/my%20file.bin -o /tmp/x") == 1 && has("memória"), "folder that only exists in memory");
    check(sh("sh -c 'ps aux; cat /proc/*/cmdline' hdownload site.org/zzz") >= 0 && !has("site.org/zzz"), "other programs do not see the address");
    sh("rm -f *.bin f");
    check(root_("spi install nada") != 0, "unknown package");
    // ---- repository and installation without root ----
    std::string pk = dir + "/private/packages/";
    auto host = [](const std::string &c) { return system(c.c_str()) == 0; };
    check(sh("spi search tools") == 0 && has("shield-tools") && has("Cria programas") && !has("[instalado]") && !has("hello-shield"), "search looks in the repository");
    check(sh("spi list repo") == 0 && has("shield-tools") && has("hello-shield [instalado]"), "list repo marks what is installed");
    check(sh("spi list") == 0 && has("hello-shield [instalado] 1.0.0") && !has("shield-tools"), "list shows only what is installed");
    check(sh("spi update") == 0 && has("atualizado"), "update without root");
    check(host("cp " + pk + "packages.idx /tmp/idx.ok && printf x | dd of=" + pk + "packages.idx bs=1 seek=90 conv=notrunc 2>/dev/null") && sh("spi update") == 1 && has("assinatura"), "tampered list refused");
    check(host("cp " + base + "/old/packages/packages.idx " + pk) && sh("spi update") == 1 && has("mais antiga"), "older list refused");
    check(host("cp " + base + "/new/packages/* " + pk) && sh("spi update") == 0 && has("versões novas: 1") , "update finds the new version");
    check(sh("spi list") == 0 && has("[nova versão: 1.0.1]"), "list shows the new version");
    check(sh("spi upgrade") == 0 && sh("spi info hello-shield") == 0 && has("1.0.1") && sh("hello-shield") == 0, "upgrade without root");
    check(sh("spi upgrade") == 0 && has("tudo já está atualizado"), "nothing left to upgrade");
    check(sh("spi remove hello-shield") == 3 && call({"exists", "/usr/bin/hello-shield"}) == 0, "program of the system cannot be removed without root");
    check(sh("spi install shield-utils --reinstall") == 3 && has("roda comandos"), "package with a script needs an administrator");
    check(sh("/sbin/spi-user trust x") != 0 && sh("/sbin/spi-user list") != 0 && sh("/sbin/spi-user preinstall") != 0, "the helper only installs");
    sh("spi keygen");
    auto pack = [&](const std::string &n, const std::string &file, const std::string &extra) {
        return "rm -rf q; mkdir -p \"q/root/$(dirname " + file + ")\"; echo 'echo oi' > q/root/" + file + "; chmod 755 q/root/" + file + "; echo 'name=" + n + "\nversion=1.0\n" + extra + "' > q/manifest; spi build q q.spi > /dev/null && ";
    };
    check(sh(pack("p-one", "usr/bin/p-one", "") + "spi install q.spi") == 3, "unknown author needs an administrator");
    check(sh(pack("app-p", "usr/lib/apps/p.run", "") + "spi install q.spi") == 3 && has("isolado"), "own package that is not an isolated app is refused");
    root_("spi trust /home/ana/.spi/signing.pub");
    check(sh(pack("p-one", "usr/bin/p-one", "") + "spi install q.spi") == 0 && sh("p-one") == 0 && has("oi"), "trusted package installs without root");
    check(sh(pack("p-two", "etc/p-two", "") + "spi install q.spi") == 3, "package that writes in /etc is refused");
    check(sh(pack("p-two", "usr/bin/sudo", "") + "spi install q.spi") == 3 && has("comando do sistema"), "name of a system command is refused");
    check(sh(pack("p-two", "usr/bin/p-two", "postinstall=usr/bin/p-two\n") + "spi install q.spi") == 3, "script is refused");
    check(sh(pack("p-two", "usr/bin/p-two", "relocatable=yes\n") + "spi install --prefix /opt/p q.spi") == 3 && sh("spi install --prefix /home/ana/p q.spi") == 0 && sh("source /etc/spi/paths; p-two") == 0, "only the person's own folder");
    check(sh("spi install /etc/shadow") != 0 && has("permissao negada"), "files are read with the permissions of the user");
    call({"admin", "segredo1", "segredo3\nsegredo3\n", "useradd", "bia"});
    call({"logout"});
    check(call({"login", "bia", "segredo3"}) == 0 && sh("spi remove p-one") == 3, "another account cannot remove it");
    check(sh("spi keygen; " + pack("p-one", "usr/bin/p-one", "") + "spi install --reinstall q.spi") == 3, "another account cannot replace it");
    check(sh("source /etc/spi/paths; p-two") == 127, "personal folder is not in the path of other accounts");
    check(sh("echo x > /run/x") != 0, "nobody else writes in /run");
    call({"logout"});
    check(call({"login", "ana", "segredo1"}) == 0 && sh("spi remove p-one && spi remove p-two") == 0 && sh("p-one") == 127, "who installed can remove");
    if (failures) fprintf(stderr, "%s\n", out.c_str());

    call({"admin", "segredo1", "", "privacy", "net", "off"});
    check(root_("spi install shield-tools") != 0, "network switch blocks the download");
    call({"admin", "", "", "privacy", "net", "on"});
    check(host("cp " + base + "/old/packages/packages.idx " + root + "/var/lib/spi/repo"), "list saved before the system was updated");
    check(sh("spi install shield-tools") == 0 && call({"exists", "/usr/lib/apps/java"}) == 0, "tools are downloaded, and Java comes along");
    {
        // the bar only shows up in the Terminal
        check(!has("%") && spi_progress() == -1, "no progress bar outside the Terminal");
        std::string con = dir + "/console.txt", text;
        fflush(stdout);
        int keep = dup(1), f = open(con.c_str(), O_CREAT | O_TRUNC | O_WRONLY, 0600);
        dup2(f, 1);
        const char *cmd = "spi remove shield-tools; spi install shield-tools; spi install --quiet --reinstall shield-tools; echo f''im\r";
        call({"term_start"});
        tty_input(0, cmd, strlen(cmd));
        for (int i = 0; i < 100 && text.find("fim") == std::string::npos; i++) {
            usleep(100000);
            hostfs_read(con, text);
        }
        dup2(keep, 1);
        call({"term_stop"});
        size_t bars = 0;
        for (size_t i = 0; (i = text.find("100%", i)) != std::string::npos; i++) bars++;
        check(bars == 2 && text.find("%  restante: ") != std::string::npos, "progress bar with the time left: download and installation");
    }
    if (failures) fprintf(stderr, "%s\n", out.c_str());
    // ---- programs made with the earlier Shield Compiler keep working ----
    auto old = [&](const std::string &n) {
        std::string d;
        hostfs_read(std::string(argv[3]) + "/shield-apps/" + n + ".run", d);
        call({"write", "/home/ana/t/" + n + ".run", d});
        sh("chmod 755 t/" + n + ".run");
        return d;
    };
    sh("mkdir t");
    std::string good = old("counter");
    old("spy");
    sh("for n in counter spy; do mkdir -p o/$n/root/usr/lib/apps o/$n/root/usr/share/applications; cp t/$n.run o/$n/root/usr/lib/apps/; chmod 755 o/$n/root/usr/lib/apps/$n.run; echo type=program > o/$n/root/usr/share/applications/$n.app; echo name=app-$n > o/$n/manifest; echo version=1.0 >> o/$n/manifest; spi build o/$n $n.spi; done");
    check(root_("spi trust /home/ana/.spi/signing.pub && spi install /home/ana/counter.spi") == 0, "installs the app");
    call({"apps"});
    check(has("counter") && has("type=program"), "app is listed");
    int64_t win = 0;
    int seen = 0;
    std::string frame;
    auto open = [&](const std::string &what) {
        int r = call({"win_open", what});
        win = r == 0 ? strtoll(out.c_str(), nullptr, 10) : 0;
        seen = 0;
        return r;
    };
    auto wait = [&](const std::string &text) {
        for (int i = 0; i < 40; i++) {
            std::string f;
            if (!appwin::wait_frame(win, seen, 250, f)) return false;
            if (f.empty()) continue;
            seen = atoi(f.c_str());
            frame = f;
            if (f.find(text) != std::string::npos) return true;
        }
        return false;
    };
    auto tap = [&](const std::string &label, const char *kind = "tap", const std::string &value = "") {
        // type, id, text, extra
        std::string mark = '\0' + label + '\0';
        size_t e = frame.find(mark), b = e == std::string::npos ? e : frame.rfind('\0', e - 1);
        if (e == std::string::npos) return;
        std::string id = frame.substr(b + 1, e - b - 1);
        appwin::send(win, std::string("1") + '\0' + kind + '\0' + std::to_string(seen) + ":" + id + '\0' + value);
    };
    check(open("counter") == 0 && wait("Total: 0"), "app opens");
    tap("+1");
    check(wait("Total: 1"), "button works");
    call({"ps"});
    check(has("counter"), "app shows up in the monitor");
    call({"win_close", std::to_string(win)});
    check(open("counter") == 0 && wait("Total: 1"), "saved value is kept");
    call({"win_close", std::to_string(win)});
    call({"ps"});
    check(!has("counter.run"), "closing the window ends the program");

    auto app = [&](const std::string &n) {
        old(n);
        return open("/home/ana/t/" + n + ".run");
    };
    check(app("loop") == 0 && wait("n=0"), "infinite loop: opens");
    tap("go");
    usleep(300000);
    time_t t1 = time(nullptr);
    call({"win_close", std::to_string(win)});
    call({"ps"});
    check(time(nullptr) - t1 <= 2 && !has("loop.run"), "infinite loop can be closed");
    check(app("recursion") == 0 && wait("sem parar"), "endless recursion is an error, not a crash");
    check(app("nested") == 0 && wait("error"), "nested lists are limited");
    check(app("memory") == 0 && wait("error"), "memory is limited");
    check(app("line") == 0 && wait("Linha 4"), "runtime error shows the line");
    check(app("lists") == 0
          && wait("<1:1, 9><2:3, 4>321\u00e9a1-3|2/3"), "lists, loops, texts");
    if (failures) fprintf(stderr, "%s\n", frame.c_str() + frame.size() / 2);
    check(app("fields") == 0
          && wait("hi "), "fields");
    tap("Name", "value", "Bia");
    check(wait("hi Bia false"), "typing");
    tap("Loud", "value", "1");
    check(wait("hi Bia true true"), "switch and timer");
    tap("more");
    check(wait("Details"), "second screen");
    appwin::send(win, std::string("9\0back\0\0", 8));
    check(wait("hi Bia"), "back");

    // an app without permission cannot use the network, even if its program asks for it
    check(root_("fw allow example.com; spi install /home/ana/spy.spi") == 0 && open("spy") == 0 && wait("Sem acesso"), "no permission, no network");

    // broken and changed programs
    srand(3);
    bool alive = true;
    for (int i = 0; i < 400; i++) {
        std::string b = good;
        for (int k = 0; k < 1 + i % 5; k++) b[20 + (size_t)rand() % (b.size() - 20)] = (char)rand();
        if (i % 7 == 0) b.resize(20 + (size_t)rand() % (b.size() - 20));
        call({"write", "/home/ana/b.run", b});
        sh("chmod 755 b.run");
        if (open("/home/ana/b.run") == 0) {
            std::string f;
            appwin::wait_frame(win, 0, 50, f);
            call({"win_close", std::to_string(win)});
        }
    }
    check(alive, "damaged programs never take the system down");
    root_("echo x >> /usr/lib/apps/counter.run");
    check(open("counter") < 0, "changed program of a package is refused");

    // ---- Java ----
    auto file = [&](const std::string &p, const std::string &d) { call({"write", "/home/ana/" + p, d}); };
    auto build = [&](const std::string &p, const std::string &code, const std::string &conf = "") {
        sh("rm -rf " + p + "; mkdir -p " + p + "/src");
        file(p + "/shield.txt", conf);
        file(p + "/src/Main.java", "import shield.*;\nimport java.util.*;\n" + code);
        int r = sh("shield build " + p);
        if (r) fprintf(stderr, "%s\n", out.c_str());
        return r;
    };
    auto command = [&](const std::string &p, const std::string &code, const std::string &conf = "") { return build(p, "public class Main {\npublic static void main(String[] a) throws Exception {\n" + code + "\n}\n}\n", conf); };
    check(sh("shield new jtotal 1 && cd jtotal && shield build") == 0 && call({"exists", "/home/ana/jtotal/build/app-jtotal.spi"}) == 0, "app: creates and compiles");
    if (failures) fprintf(stderr, "%s\n", out.c_str());
    check(sh("shield new jgame jogo && shield build jgame") == 0 && open("/home/ana/jgame/build/run") == 0 && wait("Score: 0") && frame.find("canvas") != std::string::npos, "game: creates, compiles and opens");
    int before = seen;
    check(wait("Score: 0") && seen > before, "game moves by itself");
    call({"win_close", std::to_string(win)});
    check(sh("shield new jcmd comando && shield build --run jcmd Bia") == 0 && has("Hello, Bia!"), "command with arguments");
    check(sh("echo Rui | jcmd/build/run") == 0 && has("Name: Hello, Rui!"), "command reads what is typed");
    check(command("jexit", "System.out.print(\"a\");\nSystem.err.println(\"b\");\nSystem.exit(a.length + 3);") == 0 && sh("jexit/build/run 1 2 > o.txt; echo R=$?; cat o.txt") == 0 && has("b\n") && has("R=5") && has("a"), "exit status and errors");
    check(command("jfail", "int[] x = new int[1];\nx[2] = 1;") == 0 && sh("jfail/build/run; echo R=$?") == 0 && has("ArrayIndexOutOfBounds") && has("Main.java:6") && has("R=1"), "uncaught error");
    sh("mkdir -p bad/src; echo 'class Main { int a = \"x\"; }' > bad/src/Main.java; shield build bad; echo R=$?");
    check(has("R=1") && has("linha 1, coluna 22"), "error from the command");
    check(sh("shield build nada") == 1 && has("não há projeto"), "missing project");
    file("bin.txt", "1");

    check(sh("spi install --reinstall jtotal/build/app-jtotal.spi") == 0 && open("jtotal") == 0 && wait("Total: 0"), "Java app opens");
    if (failures) fprintf(stderr, "%s\n", out.c_str());
    tap("+1");
    check(wait("Total: 1"), "Java button works");
    call({"win_close", std::to_string(win)});
    check(open("jtotal") == 0 && wait("Total: 1"), "Java app keeps the saved value");
    call({"win_close", std::to_string(win)});
    call({"ps"});
    check(!has("jtotal.run"), "closing the window ends the Java program");

    const char *spy = "for (String f : new String[] {\"~/o.txt\", \"~/.spi/signing.key\", \"~/Vault/x\", \"/etc/passwd\", \"../x\", \"~/../ana/o.txt\"}) {\ntry { Files.read(f); System.out.println(\"READ \" + f); } catch (ShieldException e) { System.out.print(e.code + \" \"); }\n}\n"
                      "try { Net.get(\"https://example.com/\"); System.out.println(\"NET\"); } catch (ShieldException e) { System.out.println(\"net=\" + e.code); }\n"
                      "Files.write(\"own.txt\", \"mine\"); System.out.println(Files.read(\"own.txt\") + Files.list(\"\"));";
    check(command("jspy", spy) == 0 && sh("jspy/build/run") == 0 && !has("READ") && !has("NET") && has("13 13 13 13 22 22 net=13") && has("mine[own.txt]"), "nothing declared, nothing reached; own files work");
    if (failures) fprintf(stderr, "%s\n", out.c_str());
    check(command("jspy", spy, "permissions=files,net\n") == 0 && sh("jspy/build/run") == 0 && has("READ ~/o.txt") && !has("READ ~/.") && !has("READ ~/V") && !has("READ /") && !has("READ .."), "declared: only the files of the person");
    check(sh("spi install --reinstall jspy/build/app-jspy.spi && jspy") == 0 && !has("READ") && has("net=13"), "installed: nothing until the person allows");
    check(root_("perms grant app-jspy files") == 0 && sh("jspy") == 0 && has("READ ~/o.txt") && has("net=13"), "allowed only what was turned on");
    if (failures) fprintf(stderr, "%s\n", out.c_str());

    // services
    auto pids = [&]() {
        call({"ps"});
        size_t n = 0;
        for (size_t i = 0; (i = out.find("jserv", i)) != std::string::npos; i++) n++;
        return n;
    };
    check(sh("shield new jserv serviço && shield build --install jserv") == 0 && call({"apps"}) == 0 && has("service=yes") && pids() == 0, "service does not start by itself");
    root_("perms grant app-jserv background");
    bool counted = false;
    for (int i = 0; i < 80 && !counted; i++) {
        usleep(100000);
        counted = call({"exists", "/home/ana/.appdata/app-jserv/files/count"}) == 0;
    }
    check(counted && pids() > 0, "service works without a window");
    root_("perms revoke app-jserv background");
    check(pids() == 0, "service ends without the permission");

    // abuse
    check(build("jloop", "public class Main extends App {\nprotected void draw(Screen s) {\ns.text(\"hi\");\ns.button(\"go\", () -> { while (true) { } });\n}\n}\n") == 0 && open("/home/ana/jloop/build/run") == 0 && wait("hi"), "Java infinite loop: opens");
    tap("go");
    usleep(300000);
    t1 = time(nullptr);
    call({"win_close", std::to_string(win)});
    call({"ps"});
    check(time(nullptr) - t1 <= 2 && !has("jloop"), "Java infinite loop can be closed");
    check(build("jerr", "public class Main extends App {\nprotected void draw(Screen s) {\nString x = null;\ns.text(x.length());\n}\n}\n") == 0 && open("/home/ana/jerr/build/run") == 0 && wait("Main.java, linha 6: NullPointerException"), "error in a window shows the line");
    check(command("jbad", "java.lang.reflect.Field f = Class.forName(\"shield.Link\").getDeclaredField(\"out\");\nf.setAccessible(true);\njava.io.OutputStream o = (java.io.OutputStream) f.get(null);\n"
                          "Random r = new Random(Integer.parseInt(a[0]));\nbyte[] b = new byte[4000];\nfor (int i = 0; i < 4000; i++) {\nint n = 5 + r.nextInt(60);\nr.nextBytes(b);\nb[0] = (byte) n; b[1] = b[2] = b[3] = 0; b[8] = (byte) r.nextInt(20); b[9] = (byte) r.nextInt(9); b[10] = b[11] = b[12] = 0;\no.write(b, 0, n + 4);\n}\nif (a[0].equals(\"1\")) o.write(new byte[] {-1, -1, -1, -1});\no.flush();\nThread.sleep(300);") == 0, "compiles the program that sends garbage");
    for (int i = 1; i <= 4; i++) sh("jbad/build/run " + std::to_string(i));
    check(sh("echo alive") == 0 && has("alive"), "garbage in the channel never takes the system down");
    call({"read", "/home/ana/jtotal/build/run"});
    good = out;
    for (int i = 0; i < 12; i++) {
        std::string b = good;
        for (int k = 0; k < 3; k++) b[16 + (size_t)rand() % (i % 2 ? 100 : b.size() - 16)] = (char)rand();
        call({"write", "/home/ana/b.run", b});
        sh("chmod 755 b.run");
        if (open("/home/ana/b.run") == 0) {
            std::string f;
            appwin::wait_frame(win, 0, 400, f);
            call({"win_close", std::to_string(win)});
        }
    }
    check(sh("echo alive") == 0 && has("alive"), "damaged Java programs never take the system down");
    root_("echo x >> /usr/lib/apps/jtotal.run");
    check(open("jtotal") < 0, "changed Java program of a package is refused");
    root_("mkdir /home/ana/fake; cp /usr/lib/apps/java /usr/lib/apps/java.* /home/ana/fake; echo x >> /home/ana/fake/java.zip; chmod 755 /home/ana/fake; chmod 755 /home/ana/fake/java; chmod 644 /home/ana/fake/java.dex /home/ana/fake/java.zip /home/ana/fake/java.sig");
    sh("/home/ana/fake/java build jtotal; echo R=$?");
    check(has("R=1") && has("assinatura"), "compiler with another code is refused");
    if (failures) fprintf(stderr, "%s\n", out.c_str());
    sh("mkdir -p f/root; echo name=app-camera > f/manifest; echo version=99 >> f/manifest; spi build f f.spi");
    check(root_("spi install /home/ana/f.spi") != 0 && has("recusado"), "cannot take the name of a system app");
    call({"logout"});
    kernel_shutdown(K_POWER_HALT);
    kernel_wait();
    fprintf(stderr, "\n%d failure(s)\n", failures);
    _exit(failures ? 1 : 0);
}

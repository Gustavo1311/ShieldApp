"""Java compiler: errors point at the right place. Then runs the tools and programs on the real kernel.
Usage: apps_test.py <build dir> <project root>"""
import os, shutil, struct, subprocess, sys
from concurrent.futures import ThreadPoolExecutor

build, root = map(os.path.abspath, sys.argv[1:3])
work = f"{build}/appstest"
shutil.rmtree(work, ignore_errors=True)
for d in ("iso", "dex", "keys", "data"): os.makedirs(f"{work}/{d}")
android = os.environ.get("ANDROID_JAR") or f"{os.environ.get('ANDROID_HOME', '')}/platforms/android-35/android.jar"
subprocess.run(["javac", "-encoding", "UTF-8", "-d", f"{work}/iso", f"{root}/host/tests/HostIsolate.java", f"{root}/app/src/main/java/com/shield/app/hal/Isolate.java"], check=True)
subprocess.run(["bash", f"{root}/tools/build_java.sh", android, f"{work}/dex", "jar"], check=True)
fails = 0


def check(ok, name, extra=""):
    global fails
    print("ok    " if ok else "FAILED", name, "" if ok else extra)
    fails += not ok


def pack(*l): return b"".join(struct.pack("<I", len(x)) + x for x in (s if isinstance(s, bytes) else s.encode() for s in l))


def unpack(b):
    out, i = [], 0
    while i < len(b):
        n = struct.unpack_from("<I", b, i)[0]
        out.append(b[i + 4:i + 4 + n])
        i += 4 + n
    return out


tool = [open(f"{work}/dex/java.{x}", "rb").read() for x in ("dex", "zip")]


def compile_(files, lang="pt"):
    if isinstance(files, str): files = {"src/Main.java": files}
    req = pack(lang, "ana", "2", "build", ".", *[y for x in files.items() for y in x])
    r = subprocess.run(["java", "-XX:TieredStopAtLevel=1", "-cp", f"{work}/iso", "HostIsolate"], input=pack("Compiler", *tool, req), capture_output=True)
    f = unpack(r.stdout)
    if not f: return 99, r.stderr.decode(), {}
    return int(f[0]), f[1].decode(), {f[i].decode(): f[i + 2] for i in range(2, len(f), 3)}


T = f"{root}/packages/shield-tools/root/usr/share/shield-tools/templates"
C = "public class Main {\n    public static void main(String[] args) {\n        %s\n    }\n}\n"
CASES = [  # code, line, column, part of the message, part of how to fix it
    (C % "int total = totl + 1;", 3, 21, 'A variável "totl" não existe', "letras maiúsculas"),
    (C % "int a = 1", 3, 17, "Falta", ""),
    (C % 'int a = "x";', 3, 17, "Esperava int, mas recebeu String", "parseInt"),
    (C % 'String a = "x;', 3, 20, "aspas", ""),
    (C % "Strin a = null;", 3, 9, 'O tipo "Strin" não existe', "import"),
    (C % "foo(1);", 3, 9, 'não tem o método foo(int)', ""),
    (C % '"a".charAt("b");', 3, 13, "não aceita (String)", ""),
    (C % "Thread.sleep(1);", 3, 9, "InterruptedException precisa ser tratado", "throws Exception"),
    (C % "int a; System.out.println(a);", 3, 35, 'A variável "a" ainda não tem valor', "= 0"),
    (C % "return; int b = 1;", 3, 17, "nunca é executada", ""),
    (C % 'new java.io.File("/sdcard").delete();', 3, 21, '"File" não funciona aqui', "shield.Files"),
    (C % 'new ProcessBuilder("ls");', 3, 13, '"ProcessBuilder" não funciona aqui', ""),
    ("import android.app.Activity;\n" + C % "", 1, 8, "não existe", "Android"),
    ("import shield.*;\npublic class Main extends App {\n}\n", 2, 14, "precisa ter o método draw(Screen)", ""),
    ("public class Main {\n    int f() { }\n" + "}\n", 2, 9, "precisa devolver", "return"),
    ("public class Main {\n    void f() { }\n", 2, 16, "Falta", ""),
    ("public class Other { }\n", 1, 14, "precisa ficar em um arquivo com o nome dela", "Other.java"),
]
OK = {
    "records": C % 'record P(int x, String y) {} var p = new P(1, """\n a"""); Object o = p; if (o instanceof P q) System.out.println(q + switch (p.x()) { case 1 -> "um"; default -> "x"; });',
    "lambdas": "import java.util.*;\nimport java.util.stream.*;\n" + C % 'System.out.println(Stream.of(3, 1).sorted().map(x -> "a" + x).collect(Collectors.toList()));',
}
REFUSED = [
    ({"shield.txt": "nome=x\n", "src/Main.java": C % ""}, 'shield.txt, linha 1: "nome" não existe'),
    ({"shield.txt": "name=x\npermissions=net, camera\n", "src/Main.java": C % ""}, 'linha 2: "camera" não é uma permissão'),
    ({"shield.txt": "name=x\n"}, "Não há código Java"),
    ({"src/A.java": "class A { }"}, "Falta por onde começar"),
    ({"src/A.java": (C % "").replace("Main", "A"), "src/B.java": (C % "").replace("Main", "B")}, "main=A"),
]
with ThreadPoolExecutor(min(6, os.cpu_count() or 1)) as ex:
    R = ex.map(compile_, [c[0] for c in CASES])
    for (src, line, col, part, fix), (st, text, _) in zip(CASES, R):
        ok = st == 1 and f"Main.java, linha {line}, coluna {col}\033" in text and part in text and fix in text and ("Como resolver" in text or not fix) and text.count("Erro em ") == 1
        check(ok, f"{line}:{col} {part}", "\n" + src + text)
    for n, (st, text, files) in zip(OK, ex.map(compile_, OK.values())): check(st == 0 and files["build/run"].startswith(b"#!native javavm\n"), n, text)
    for (_, part), (st, text, _) in zip(REFUSED, ex.map(compile_, [x[0] for x in REFUSED])): check(st == 1 and part in text, part, text)
st, text, _ = compile_(C % "int a = b; \n int c = d;")
check(text.count("Erro em ") == 2 and "2 erros" in text, "all errors at once", text)
st, text, _ = compile_(C % "int a = b;", "en")
check("Error in src/Main.java, line 3, column 17" in text and "How to fix: " in text and "cannot be resolved" in text, "messages in English", text)
st, text, files = compile_({"shield.txt": "name=Olá Mundo\npermissions=net location\nicon=sun\ncolor=red\n", "src/Main.java": C % "", "assets/a.txt": "x"})
m = files.get("build/package/manifest", b"").decode()
check(st == 0 and "name=app-ola-mundo\n" in m and "permissions=net,location\n" in m and "build/package/root/usr/bin/ola-mundo" in files, "package", text + m)

# real system: packages are built, downloaded, checked and used
for a in ("arm", "arm64", "x64"): open(f"{work}/dex/tor-{a}.gz", "w").write("not the real Tor")
subprocess.run([f"{build}/tools/mkrootfs", f"{root}/rootfs", f"{root}/packages", f"{work}/shieldos.zip", f"{work}/keys", f"{work}/dex", "7"], check=True, stderr=subprocess.DEVNULL)
# an older list, and a newer one with a new version of a package
src = f"{work}/pk"
shutil.copytree(f"{root}/packages", src, ignore=shutil.ignore_patterns("src"))
shutil.rmtree(f"{src}/java")
for d, n in (("old", "5"), ("new", "9")):
    os.makedirs(f"{work}/{d}")
    if d == "new":
        m = open(f"{src}/hello-shield/manifest").read()
        open(f"{src}/hello-shield/manifest", "w").write(m.replace("version=1.0.0", "version=1.0.1"))
    subprocess.run([f"{build}/tools/mkrootfs", f"{root}/rootfs", src, f"{work}/{d}/shieldos.zip", f"{work}/keys", "", n], check=True, stderr=subprocess.DEVNULL)
r = subprocess.run([f"{build}/test_apps", f"{work}/shieldos.zip", f"{work}/data", f"{root}/host/tests"], stdout=subprocess.DEVNULL, timeout=500, env={**os.environ, "SHIELD_ISOLATE": f"{work}/iso"})
check(r.returncode == 0, "tools and programs on the real kernel")
sys.exit(1 if fails else 0)

#!/usr/bin/env python3
"""Percorre a interface do Shield OS num emulador Android e salva capturas.
Uso: ui_test.py <app-debug.apk> <shieldos.zip> <pasta_capturas> <app-release.apk>"""
import os, re, subprocess, sys, time, urllib.request
import xml.etree.ElementTree as ET

apk, rootfs, shots, release = sys.argv[1:5]
OLD = "https://github.com/Gustavo1311/ShieldApp/releases/download/build-8/ShieldApp-build-8.apk"
PKG = "com.shield.app"
os.makedirs(shots, exist_ok=True)
count = 0


def adb(*a, check=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=120)
    if check and r.returncode:
        raise SystemExit(f"adb {a}: {r.stderr.decode()}{r.stdout.decode()}")
    return r.stdout


def shot(name):
    global count
    count += 1
    time.sleep(0.7)
    open(f"{shots}/{count:02d}-{name}.png", "wb").write(adb("exec-out", "screencap", "-p"))


def nodes():
    adb("shell", "rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml")
    raw = adb("exec-out", "cat", "/sdcard/u.xml").decode("utf-8", "replace")
    try:
        return list(ET.fromstring(raw).iter("node"))
    except ET.ParseError:
        return []


def match(n, t):
    return t in (n.get("text"), n.get("content-desc"))


def find(t, timeout=25):
    end = time.time() + timeout
    while time.time() < end:
        for n in nodes():
            if match(n, t):
                return n
        time.sleep(0.5)
    shot("FALHA")
    vis = [n.get("text") or n.get("content-desc") for n in nodes()]
    logs()
    raise SystemExit(f"FALHOU: '{t}' nao apareceu. Na tela: {[v for v in vis if v]}")


def tap(t, timeout=25):
    n = find(t, timeout)  # com um dialogo aberto, os botoes dele vem primeiro
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(0.6)


def write(field, s):
    tap(field)
    adb("shell", "input", "text", s.replace(" ", "%s"))
    time.sleep(0.4)


def key(k):
    adb("shell", "input", "keyevent", k)
    time.sleep(0.6)


def swipe(x1, y1, x2, y2):
    adb("shell", "input", "swipe", *map(str, (x1, y1, x2, y2, 250)))
    time.sleep(0.8)


def logs():
    log = adb("logcat", "-d").decode("utf-8", "replace")
    open(f"{shots}/logcat.txt", "w").write(log)
    bad = [l for l in log.splitlines() if re.search(r"FATAL EXCEPTION|Fatal signal|ANR in " + PKG, l)]
    if bad:
        i = log.find(bad[0])
        print(log[i:i + 5000])
    return bad


def step(s):
    print("ok    ", s, flush=True)


def unlock(password):
    find("Deslize para cima para desbloquear")
    swipe(500, 1500, 500, 600)
    write("Senha", password)
    tap("Entrar")


def overview():
    if not any(match(n, "Visão geral") for n in nodes()):
        key("KEYCODE_BACK")  # com o teclado aberto a barra de gestos some
    tap("Visão geral")


def app(name):
    tap("Mostrar aplicativos") if any(match(n, "Mostrar aplicativos") for n in nodes()) else None
    tap(name)


def on_screen(t):
    return any(match(n, t) for n in nodes())


def confirm_password():
    time.sleep(1.5)
    if on_screen("Confirme sua senha"):
        write("Senha", "segredo1")
        tap("Confirmar")


def create_account():
    write("Nome de usuário", "ana")
    write("Senha (mínimo 6 caracteres)", "segredo1")
    write("Repita a senha", "segredo1")
    key("KEYCODE_ESCAPE")
    tap("Criar conta")
    find("Buscar aplicativos")


DATA = f"/data/data/{PKG}/files/shieldos"


def put_zip():
    """Entrega o zip desta versao (ainda nao publicado) como um download ja concluido."""
    adb("push", rootfs, "/data/local/tmp/shieldos.zip", check=True)
    adb("shell", f"cp /data/local/tmp/shieldos.zip {DATA}/shieldos.zip && "
        f"chown $(stat -c %u:%g {DATA}) {DATA}/shieldos.zip && restorecon {DATA}/shieldos.zip", check=True)


adb("root")
adb("wait-for-device")
time.sleep(2)

# ---------- atualizacao a partir da versao publicada ----------
urllib.request.urlretrieve(OLD, "/tmp/old.apk")
adb("install", "/tmp/old.apk", check=True)
adb("shell", "am", "start", "-n", PKG + "/.MainActivity", check=True)
find("Crie sua conta", 120)
create_account()
tap("Arquivos")
find("README.txt")
tap("Adicionar")
tap("Nova pasta")
write("Nome da pasta", "antiga")
tap("Criar")
find("antiga")
overview()
app("Cofre")
write("Senha do cofre", "cofre-123")
write("Repita a senha", "cofre-123")
key("KEYCODE_ESCAPE")
tap("Criar cofre")
find("Cofre trancado", 60)
adb("shell", "am", "force-stop", PKG)
adb("install", "-r", release, check=True)
put_zip()
adb("shell", "am", "start", "-n", PKG + "/.MainActivity", check=True)
find("Deslize para cima para desbloquear", 120)
unlock("segredo1")
find("Buscar aplicativos")
for a in ["Arquivos", "Terminal", "Editor de Texto", "Cofre", "Monitor", "Calculadora", "Programas", "Configurações"]:
    find(a)
tap("Arquivos")
find("antiga")
overview()
app("Cofre")
find("Cofre trancado")
write("Senha do cofre", "cofre-123")
key("KEYCODE_ESCAPE")
tap("Abrir")
find("Cofre aberto", 60)
if logs():
    raise SystemExit("FALHOU: travou na atualizacao")
step("atualiza do build-8 por cima, com conta, arquivos e cofre preservados")
adb("shell", "am", "force-stop", PKG)
adb("uninstall", PKG, check=True)
time.sleep(20)  # o Android ainda encerra a tarefa antiga e mataria o processo novo

# ---------- instalacao nova ----------
adb("install", "-r", apk, check=True)
adb("shell", "run-as", PKG, "mkdir", "-p", "files/shieldos", check=True)
put_zip()
adb("logcat", "-c")
adb("shell", "am", "start", "-n", PKG + "/.MainActivity", "--ez", "ui_test", "true", check=True)

find("Crie sua conta", 90)
shot("conta")
create_account()
find("Calculadora")
shot("aplicativos")
step("primeira conta e entrada")

tap("Barra superior")
find("Tema escuro: ligado")
shot("configuracoes-rapidas")
tap("Bloquear")
shot("bloqueio")
swipe(500, 1500, 500, 600)
write("Senha", "errada99")
tap("Entrar")
find("Senha incorreta")
shot("senha-incorreta")
write("Senha", "segredo1")
tap("Entrar")
find("Buscar aplicativos")
step("bloqueio recusa senha errada e aceita a certa")

app("Arquivos")
find("README.txt")
shot("arquivos")
tap("Adicionar")
shot("arquivos-menu")
tap("Nova pasta")
write("Nome da pasta", "fotos")
tap("Criar")
find("fotos")
tap("README.txt")
find("Documento")
shot("editor")
overview()
shot("janelas")
step("arquivos, editor e janelas")

app("Terminal")
find("Terminal")
time.sleep(3)
adb("shell", "input", "text", "shieldfetch")
key("KEYCODE_ENTER")
time.sleep(2)
adb("shell", "input", "text", "touch%sfeito")
key("KEYCODE_ENTER")
time.sleep(1)
shot("terminal")
overview()
tap("Dock: Arquivos")
find("feito")
overview()
step("terminal na mesma sessao")

app("Programas")
find("shield-utils")
shot("programas")
tap("shield-utils")
find("Permissões")
tap("Sensores")
write("Senha", "segredo1")
tap("Confirmar")
time.sleep(4)
if not any(match(n, "Sensores") and n.get("checked") == "true" for n in nodes()):
    shot("FALHA")
    raise SystemExit("FALHOU: permissao nao foi concedida")
shot("programa-permissoes")
overview()
step("permissao com senha de administrador")

app("Configurações")
find("Aparência")
shot("configuracoes")
tap("Privacidade")
tap("Localização")
find("Localização ligada")
shot("privacidade")
key("KEYCODE_BACK")
tap("Firewall")
find("Bloquear por padrão")
shot("firewall")
key("KEYCODE_BACK")
tap("Sobre")
find("Shield OS")
shot("sobre")
key("KEYCODE_BACK")
tap("Aparência")
tap("Tema escuro")
find("Cor Verde")
shot("tema-claro")
overview()
step("configuracoes e tema claro")

app("Cofre")
write("Senha do cofre", "cofre-123")
write("Repita a senha", "cofre-123")
key("KEYCODE_ESCAPE")
tap("Criar cofre")
find("Cofre trancado", 60)
write("Senha do cofre", "cofre-123")
key("KEYCODE_ESCAPE")
tap("Abrir")
find("Cofre aberto", 60)
shot("cofre")
overview()
app("Monitor")
find("Processos")
shot("monitor")
overview()
app("Calculadora")
for k in ["7", "×", "6", "="]:
    tap(k)
find("42")
shot("calculadora")
step("cofre, monitor e calculadora")

adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
adb("shell", "settings", "put", "system", "user_rotation", "1")
time.sleep(2)
overview()
shot("paisagem-janelas")
app("Configurações")
find("Aparência")
shot("paisagem-configuracoes")
adb("shell", "settings", "put", "system", "user_rotation", "0")
time.sleep(2)
step("paisagem")

key("KEYCODE_POWER")
time.sleep(1)
key("KEYCODE_WAKEUP")
adb("shell", "wm", "dismiss-keyguard")
find("Deslize para cima para desbloquear")
step("bloqueia quando a tela apaga")
unlock("segredo1")
overview() if not on_screen("Buscar aplicativos") else None
app("Programas")
if not on_screen("Remover"):
    tap("Calculadora")
tap("Remover")
find("Remover Calculadora?")
tap("Remover")
confirm_password()
find("Disponíveis")
shot("calculadora-removida")
tap("Barra superior")
tap("Desligar")
tap("Reiniciar")
find("Deslize para cima para desbloquear", 90)
step("reinicio")
adb("shell", "am", "force-stop", PKG)
adb("shell", "am", "start", "-n", PKG + "/.MainActivity", "--ez", "ui_test", "true")
unlock("segredo1")
find("Buscar aplicativos")
app("Cofre")
find("Cofre trancado")
step("dados preservados e cofre trancado apos reiniciar")

overview()
app("Programas")
find("Disponíveis")
tap("Calculadora")
tap("Instalar")
confirm_password()
time.sleep(4)
overview()
app("Calculadora")
find("=")
step("aplicativo removido nao volta sozinho e pode ser reinstalado")
overview()
tap("Fechar Calculadora")
adb("shell", f"echo x >> {DATA}/rootfs/usr/lib/apps/calculator.dex", check=True)
app("Calculadora")
find("Aplicativo recusado")
shot("aplicativo-recusado")
tap("Fechar")
step("codigo adulterado e recusado")

if logs():
    raise SystemExit("FALHOU: o app travou (veja logcat.txt)")
print("\nTODOS OS PASSOS PASSARAM")

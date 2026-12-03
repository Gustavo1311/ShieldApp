#!/usr/bin/env python3
"""Percorre a interface do Shield OS num emulador Android e salva capturas.
Uso: ui_test.py <app-debug.apk> <shieldos.zip> <pasta_capturas>"""
import os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

apk, rootfs, shots = sys.argv[1:4]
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
    adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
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
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", find(t, timeout).get("bounds")))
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


adb("install", "-r", apk, check=True)
# o zip desta versao ainda nao foi publicado: entrega como um download ja concluido
adb("push", rootfs, "/data/local/tmp/shieldos.zip", check=True)
adb("shell", "run-as", PKG, "mkdir", "-p", "files/shieldos", check=True)
adb("shell", "run-as", PKG, "cp", "/data/local/tmp/shieldos.zip", "files/shieldos/shieldos.zip", check=True)
adb("logcat", "-c")
adb("shell", "am", "start", "-n", PKG + "/.MainActivity", "--ez", "ui_test", "true", check=True)

find("Crie sua conta", 90)
shot("conta")
write("Nome de usuário", "ana")
write("Senha (mínimo 6 caracteres)", "segredo1")
write("Repita a senha", "segredo1")
key("KEYCODE_ESCAPE")
tap("Criar conta")
find("Buscar aplicativos")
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

if logs():
    raise SystemExit("FALHOU: o app travou (veja logcat.txt)")
print("\nTODOS OS PASSOS PASSARAM")

#!/usr/bin/env python3
"""Goes through the Shield OS interface on an Android emulator and saves screenshots.
Usage: ui_test.py <app-debug.apk> <shieldos.zip> <screenshot folder> <app-release.apk>"""
import json, os, re, subprocess, sys, time, urllib.request, zipfile
import imageio_ffmpeg
import xml.etree.ElementTree as ET

apk, rootfs, shots, release = sys.argv[1:5]
LATEST = "https://github.com/Gustavo1311/ShieldApp/releases/latest"  # leads to the published version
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
    shot("FAILED")
    vis = [n.get("text") or n.get("content-desc") for n in nodes()]
    logs()
    raise SystemExit(f"FAILED: '{t}' did not appear. On screen: {[v for v in vis if v]}")


def tap(t, timeout=25):
    n = find(t, timeout)  # with an open dialog, its buttons come first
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


def on_screen(t):
    return any(match(n, t) for n in nodes())


def home():
    """Goes back to the home screen using only the Back button."""
    for _ in range(25):
        ns = nodes()
        if any(match(n, MENU) for n in ns):
            return
        if any(match(n, SAVE_DISCARD) for n in ns):
            tap(SAVE_DISCARD)
        else:
            key("KEYCODE_BACK")
    find(MENU, 1)


MENU, SAVE_DISCARD = "Menu de aplicativos", "Descartar"


def app(name):
    home()
    tap(MENU)
    tap(name)


def scroll(t):
    time.sleep(1.5)
    for _ in range(6):
        if on_screen(t):
            return
        swipe(540, 1700, 540, 900)
    find(t, 1)


def center(t):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", find(t).get("bounds")))
    return (x1 + x2) // 2, (y1 + y2) // 2


def hold(t):
    x, y = center(t)
    adb("shell", "input", "swipe", *map(str, (x, y, x, y, 900)))
    time.sleep(0.8)


def drag(a, b):
    adb("shell", "input", "draganddrop", *map(str, (*a, *b, 1500)))
    time.sleep(1.2)


def need(cond, why):
    if not cond:
        shot("FAILED")
        logs()
        raise SystemExit("FAILED: " + why)


def switch_account(name, password):
    home()
    tap(BAR)
    tap("Bloquear")
    swipe(500, 1500, 500, 600)
    find("Senha")
    key("KEYCODE_ESCAPE")
    time.sleep(1)
    shot("lock-" + name)
    tap("Trocar de conta")
    tap(name)
    tap("Sair")
    time.sleep(3)
    unlock(password)
    find(MENU)


def finger(n=1):
    time.sleep(2)
    adb("emu", "finger", "touch", str(n))
    time.sleep(1)
    adb("emu", "finger", "remove")
    time.sleep(1.5)


def popup(*names):
    """Options of the floating menu, which is another window. With one name, taps it."""
    time.sleep(1)
    adb("shell", "rm -f /sdcard/w.xml; uiautomator dump --windows /sdcard/w.xml")
    raw = adb("exec-out", "cat", "/sdcard/w.xml").decode("utf-8", "replace")
    found = {n.get("text") or n.get("content-desc"): n for n in ET.fromstring(raw).iter("node")}
    if len(names) == 1:
        need(names[0] in found, f"'{names[0]}' is not in the menu: {list(found)}")
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", found[names[0]].get("bounds")))
        adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
        time.sleep(1)
    return found


def keyboard():
    return b"mInputShown=true" in adb("shell", "dumpsys", "input_method")


BAR = "Barra superior"


def confirm_password():
    time.sleep(1.5)
    if on_screen("Confirme sua senha"):
        write("Senha", "segredo1")
        tap("Confirmar")


def account(*labels):
    name, p1, p2, create = labels
    write(name, "ana")
    write(p1, "segredo1")
    write(p2, "segredo1")
    key("KEYCODE_ESCAPE")
    tap(create)


PT = ("Nome de usuário", "Senha (mínimo 6 caracteres)", "Repita a senha", "Criar conta")
EN = ("Username", "Password (at least 6 characters)", "Repeat the password", "Create account")
DATA = f"/data/data/{PKG}/files/shieldos"


def put(src, dst):
    adb("push", src, "/data/local/tmp/x", check=True)
    adb("shell", f"mkdir -p $(dirname {dst}) && cp /data/local/tmp/x {dst} && chown -R $(stat -c %u:%g /data/data/{PKG}) {DATA} && restorecon -R {DATA}", check=True)


def launch(*extra):
    adb("shell", "am", "start", "-n", PKG + "/.MainActivity", *extra, check=True)


def permissions(*refuse):
    """Answers the permission dialogs of Android, refusing the ones named."""
    asked = []
    end = time.time() + 25
    while time.time() < end and len(asked) < 3:
        ns = nodes()
        msg = " ".join(n.get("text") or "" for n in ns)
        kind = next((k for k in ("pictures", "audio", "location") if k in msg and "allow" in msg.lower()), None)
        if not kind or kind in asked:
            time.sleep(0.7)
            continue
        if not asked: shot("permissions")
        want = r"don.t allow" if kind in refuse else r"while using the app"
        b = next((n for n in ns if re.fullmatch(want, n.get("text") or "", re.I)), None)
        if b is None: continue
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", b.get("bounds")))
        adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
        asked.append(kind)
        time.sleep(1)
    need(len(asked) == 3, f"permissions asked: {asked}")


def refused(what, act):
    """A refused permission shows a message at the bottom center, then the phone settings."""
    for _ in range(5):  # a slow emulator may read the screen only after the message is gone
        act()
        grab = subprocess.Popen(["adb", "exec-out", "screencap", "-p"], stdout=open(f"{shots}/refused-{what}.png", "wb"))
        n = next((n for n in nodes() if match(n, f"Permissão recusada: {what}. Abrindo as configurações do celular…")), None)
        if n is not None: break
        grab.wait()
        time.sleep(5)
        key("KEYCODE_BACK")
        time.sleep(3)
    need(n is not None, "refused permission without a message")
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    floor = 1200 if what == "localização" else 1800  # above the keyboard of the Terminal
    need(abs((x1 + x2) / 2 - 540) < 12 and y1 > floor, f"message is not at the bottom center: {n.get('bounds')}")
    grab.wait()
    time.sleep(4)
    need(b"com.android.settings" in adb("shell", "dumpsys activity activities | grep -i resumedactivity"), "phone settings did not open")
    shot("phone-settings")


def term(line, wait=2):
    adb("shell", "input", "text", "'" + line.replace(" ", "%s") + "'")
    key("KEYCODE_ENTER")
    time.sleep(wait)


def exists(path, timeout=40):
    for _ in range(timeout):
        if b"yes" in adb("shell", f"[ -s '{DATA}/rootfs{path}' ] && echo yes"): return True
        time.sleep(1)
    return False


def put_packages():
    for f in ["shield-tools.spi", "java.spi", "hello-shield.spi", "tor-x64.spi", "packages.idx"]:
        put(f"{os.path.dirname(rootfs)}/packages/{f}", f"{DATA}/packages/{f}")


def content(path):
    return adb("exec-out", "cat", f"{DATA}/rootfs{path}")


adb("root")
adb("wait-for-device")
time.sleep(2)
adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")  # Android notice on the first full screen

# ---------- update from the published version ----------
old = urllib.request.urlopen(LATEST).url.rsplit("/", 1)[1]
urllib.request.urlretrieve(f"{LATEST[:-7]}/download/{old}/ShieldApp-{old}.apk", "/tmp/old.apk")
adb("install", "/tmp/old.apk", check=True)
launch()
find("Idioma / Language", 60)
tap("Português")
tap("Continuar")
permissions()
find("Crie sua conta", 120)
account(*PT)
find("Você pode mudar isso depois em Configurações.", 60)
tap("Continuar")
tap("Começar a usar")
find(MENU)
hold("Barra: Terminal")
tap("Remover da barra")
app("Arquivos")
tap("Pasta pessoal")
tap("Nova pasta")
write("Nome da pasta", "antiga")
tap("Criar")
find("antiga")
app("Cofre")
write("Senha do cofre", "cofre-123")
write("Repita a senha", "cofre-123")
key("KEYCODE_ESCAPE")
tap("Criar cofre")
find("Cofre trancado", 60)
app("Terminal")
time.sleep(3)
term("spi install shield-tools", 30)
OLD = exists("/usr/bin/shield-compiler", 60)  # versions up to build-59 made programs in another language
if OLD:
    term("shield-tools new velho counter")
    term("shield-tools install velho", 8)
    need(exists("/usr/lib/apps/velho.run"), "program of the older version was not installed")
adb("shell", "am", "force-stop", PKG)
adb("install", "-r", release, check=True)
put(rootfs, f"{DATA}/shieldos.zip")
launch()
unlock("segredo1")
find("Barra: Programas")
if on_screen("Barra: Terminal"):
    raise SystemExit("FAILED: the customized bar was lost in the update")
tap(MENU)
for a in ["Arquivos", "Terminal", "Editor de Texto", "Cofre", "Monitor", "Calculadora", "Programas", "Configurações", "Galeria", "Câmera", "Vídeo", "Música", "Atualizações"]:
    find(a)
need(not on_screen("sysinfo") and not on_screen("hello-shield"), "command-line tools are still in the menu")
if OLD:
    scroll("velho")
    tap("velho")
    find("Total: 0")
    tap("+1")
    find("Total: 1")
    shot("older-program")
    app("Terminal")
    time.sleep(3)
    put_packages()
    term("spi install --reinstall shield-tools > novo.txt 2>&1; echo fim > fim.txt", 5)
    if not exists("/home/ana/fim.txt", 60) or not exists("/usr/lib/apps/java", 2):
        print(content("/home/ana/novo.txt").decode(), content("/var/log/audit.log").decode()[-1500:], adb("shell", f"ls -la {DATA}/packages {DATA}/rootfs/home/ana; cat {DATA}/rootfs/boot/api").decode())
    need(exists("/usr/bin/shield") and exists("/usr/lib/apps/java"), "the new tools were not installed over the old ones")
tap("Arquivos")
find("Download")
find("antiga")
app("Cofre")
find("Cofre trancado")
write("Senha do cofre", "cofre-123")
key("KEYCODE_ESCAPE")
tap("Abrir")
find("Cofre aberto", 60)
if logs():
    raise SystemExit("FAILED: crashed in the update")
step(f"updates over {old}, keeping account, bar, files and vault")
adb("shell", "am", "force-stop", PKG)
adb("uninstall", PKG, check=True)
time.sleep(20)  # Android is still ending the old task and would kill the new process

# ---------- new installation in Portuguese ----------
adb("install", "-r", apk, check=True)
put(rootfs, f"{DATA}/shieldos.zip")
adb("logcat", "-c")
launch("--ez", "ui_test", "true")
find("Idioma / Language", 60)
tap("Português")
shot("language")
tap("Continuar")
permissions("audio", "location")
find("Crie sua conta", 90)
shot("account")
account(*PT)
find("Você pode mudar isso depois em Configurações.", 60)
shot("first-appearance")
tap("Continuar")
find("Começar a usar")
shot("first-privacy")
tap("Começar a usar")
find(MENU)
shot("home-screen")
tap(MENU)
find("Calculadora")
shot("menu")
need(not on_screen("Barra: Arquivos"), "the bar shows outside the home screen")
swipe(540, 900, 540, 1700)
find(MENU)
step("initial setup in Portuguese; pulling the menu goes back to the home screen")

tap(BAR)
find("Rede: ligado")
for x in ["Bluetooth: desligado", "Captura de tela", "Brilho", "Som", "Abrir configurações", "Desligar"]:
    if x.startswith("Bluetooth"): need(on_screen(x) or on_screen("Bluetooth: ligado"), "no Bluetooth in the panel")
    else: find(x)
need(not any(re.match("(Tema escuro|Localização|Câmera|Microfone|Sensores|Vibração)(:|$)", n.get("content-desc") or n.get("text") or "") for n in nodes()), "old switches in the panel")
shot("quick-settings")


def slide(name, part):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", find(name).get("bounds")))
    adb("shell", "input", "tap", str(int(x1 + (x2 - x1) * part)), str((y1 + y2) // 2))
    time.sleep(1)


def volume():
    t = adb("shell", "cmd media_session volume --stream 3 --get").decode()
    return int(re.search(r"volume is (\d+)", t)[1])


slide("Som", 0.9)
high = volume()
slide("Som", 0.2)
need(volume() < high, "the sound bar does not change the volume")
dark = lambda: b"screenBrightness=0.1" in adb("shell", "dumpsys window windows") or b"sbrt=0.1" in adb("shell", "dumpsys window windows")
slide("Brilho", 0.15)
shot("quick-settings-bars")
need(dark(), "the brightness bar does not change the window")
slide("Brilho", 0.9)
tap("Captura de tela")
for _ in range(20):
    png = adb("shell", f"ls {DATA}/rootfs/home/ana/Midia/Capturas").decode().split()
    if png: break
    time.sleep(1)
need(png, "no screenshot was saved")
time.sleep(2)
image = content("/home/ana/Midia/Capturas/" + png[0])
open(f"{shots}/shield-screenshot.png", "wb").write(image)
need(image[:4] == b"\x89PNG" and len(image) > 20000, "the screenshot is empty")
adb("shell", f"rm -rf {DATA}/rootfs/home/ana/Midia")  # the gallery is tested empty
tap(BAR)
tap("Rede: ligado")
confirm_password()
time.sleep(2)
tap(BAR)
tap("Rede: desligado")
confirm_password()
time.sleep(2)
tap(BAR)
find("Rede: ligado")
tap("Bluetooth: ligado" if on_screen("Bluetooth: ligado") else "Bluetooth: desligado")
time.sleep(4)
need(b"com.android.settings" in adb("shell", "dumpsys activity activities | grep -i resumedactivity"), "the Bluetooth screen did not open")
key("KEYCODE_BACK")
time.sleep(2)
if on_screen("Senha") or on_screen("Deslize para cima para desbloquear"): unlock("segredo1")
find(MENU)
step("quick panel: network, screenshot, Bluetooth, brightness and sound")
tap(BAR)
tap("Bloquear")
swipe(500, 1500, 500, 600)
write("Senha", "errada99")
tap("Entrar")
find("Senha incorreta")
write("Senha", "segredo1")
tap("Entrar")
find(MENU)
step("lock refuses a wrong password and accepts the right one")

# ---------- photos, videos and music ----------
def make(*a):
    subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), "-y", "-loglevel", "error", *a], check=True)


def playing():
    return "state=PLAYING" in adb("shell", "dumpsys", "media_session").decode("utf-8", "replace") or "state=3" in adb("shell", "dumpsys", "media_session").decode("utf-8", "replace")


def pick(*names):
    """Chooses files in the Android picker."""
    time.sleep(3)
    if not on_screen(names[0]):
        if on_screen("Show roots"):
            tap("Show roots")
        tap("Downloads")
        time.sleep(2)
    if len(names) == 1:
        tap(names[0])
        return
    for n in names:
        hold(n) if n == names[0] else tap(n)
    shot("picker")
    tap("Select" if on_screen("Select") else "SELECT" if on_screen("SELECT") else "Open")


make("-f", "lavfi", "-i", "testsrc2=size=1600x1200", "-frames:v", "1", "/tmp/praia.jpg")
make("-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=30", "-f", "lavfi", "-i", "sine=440", "-t", "40", "-pix_fmt", "yuv420p", "/tmp/onda.mp4")
with open("/tmp/onda.mp4", "ab") as f:  # valid empty block: goes beyond the old 32 MB limit
    f.write((36 * 1024 * 1024).to_bytes(4, "big") + b"free" + bytes(36 * 1024 * 1024 - 8))
make("-f", "lavfi", "-i", "sine=330", "-t", "60", "-metadata", "title=Mar", "-metadata", "artist=Banda Teste", "/tmp/mar.mp3")
for f in ["praia.jpg", "onda.mp4", "mar.mp3"]:
    adb("push", "/tmp/" + f, "/sdcard/Download/" + f, check=True)
    adb("shell", "content", "call", "--uri", "content://media", "--method", "scan_file", "--arg", "/storage/emulated/0/Download/" + f)
home()
tap(MENU)
tap("Galeria")
find("Nenhuma foto ainda")
key("KEYCODE_BACK")
find("Buscar aplicativos")  # opened from the menu: goes back to the menu
tap("Galeria")
tap("Importar do Android")
pick("praia.jpg", "onda.mp4")
find("onda.mp4", 60)
find("praia.jpg")
time.sleep(3)
shot("gallery")
tap("Novo álbum")
write("Nome do álbum", "Ferias")
tap("Criar")
time.sleep(1)
tap("praia.jpg")
find("Informações")
shot("photo")
tap("Informações")
time.sleep(2)
need(any("1600 × 1200" in (n.get("text") or "") and "JPG" in n.get("text") for n in nodes()), "photo information")
shot("photo-information")
tap("Fechar")
tap("Renomear")
write("Novo nome", "_azul")
key("KEYCODE_ENTER")
find("praia_azul.jpg")
tap("Salvar no celular")
tap("Salvar")
time.sleep(4)
need(b"praia_azul.jpg" in adb("shell", "ls '/sdcard/Pictures/Shield OS'"), "photo was not saved on the phone")
tap("Mover para álbum")
tap("Ferias")
find("Álbuns")
tap("Álbuns")
find("Ferias")
time.sleep(1)
shot("albums")
tap("Ferias")
find("praia_azul.jpg")
home()
app("Galeria")
tap("Tudo")
tap("onda.mp4")
tap("Reproduzir")
time.sleep(6)
shot("video")
key("KEYCODE_BACK")
find("Informações")  # opened by Gallery: goes back to it
home()
step("gallery: import, album, information, rename, save, move and video larger than 32 MB")

app("Vídeo")
find("onda.mp4")
time.sleep(1)
shot("video-list")
home()
app("Música")
tap("Importar do Android")
pick("mar.mp3")
tap("Mar", 60)
time.sleep(3)
need(playing(), "the music did not play")
tap("Tocando agora")
time.sleep(2)
shot("music")
home()
need(playing(), "the music stopped when leaving the app")
key("KEYCODE_POWER")
time.sleep(8)
need(playing(), "the music stopped with the screen off")
key("KEYCODE_WAKEUP")
adb("shell", "wm", "dismiss-keyguard")
unlock("segredo1")
tap("Visão geral")
tap("Fechar Música")
time.sleep(1)
need(not playing(), "closing the music did not stop the sound")
step("music continues outside the app and with the screen off; closing stops it")

# ---------- camera ----------
app("Câmera")
find("Tirar foto")
time.sleep(3)
shot("camera")
tap("Tirar foto")
time.sleep(4)
PHOTOS = f"{DATA}/rootfs/home/ana/Midia/Camera"


def saved():
    return adb("shell", "ls", PHOTOS).decode().split()


need(len(saved()) == 1, f"photo was not saved: {saved()}")
tap("Grade")
tap("Trocar de câmera")
time.sleep(3)
tap("Tirar foto")
time.sleep(4)
need(len(saved()) == 2, "the front camera did not take a photo")
tap("Vídeo")
time.sleep(3)
x, y = center("Gravar vídeo")
refused("microfone", lambda: adb("shell", "input", "tap", str(x), str(y)))
adb("shell", "pm", "grant", PKG, "android.permission.RECORD_AUDIO", check=True)
key("KEYCODE_BACK")
time.sleep(3)
x, y = center("Gravar vídeo")
adb("shell", "input", "tap", str(x), str(y))
time.sleep(7)
shot("camera-recording")
adb("shell", "input", "tap", str(x), str(y))
time.sleep(4)
vids = [f for f in saved() if f.endswith(".mp4")]
need(len(vids) == 1, f"video was not saved: {saved()}")
adb("pull", f"{PHOTOS}/{vids[0]}", "/tmp/gravado.mp4", check=True)
probe = subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), "-i", "/tmp/gravado.mp4"], capture_output=True, text=True).stderr
need("Video:" in probe and "Audio:" in probe, "video without image or sound: " + probe[-600:])


def camera_open():
    s = adb("shell", "dumpsys", "media.camera").decode("utf-8", "replace")
    m = re.search(r"Active Camera Clients:\s*\[(.*?)\]", s, re.S)
    need(m, "the camera dumpsys changed: " + s[:600])
    return "PID" in m.group(1)


need(camera_open(), "the camera should be on")
adb("shell", "settings", "put", "system", "user_rotation", "1")
time.sleep(4)
shot("camera-landscape")
time.sleep(1)
x, y = center("Gravar vídeo")
adb("shell", "input", "tap", str(x), str(y))
time.sleep(4)
adb("shell", "settings", "put", "system", "user_rotation", "0")
time.sleep(4)
shot("camera-rotated-recording")
tap("Parar gravação")
time.sleep(3)
need(len(saved()) == 4, f"video recorded while rotating was not saved: {saved()}")
adb("shell", "settings", "put", "system", "user_rotation", "0")
time.sleep(3)
tap("Barra superior")
tap("Câmera: ligado")
confirm_password()
find("A câmera está desligada na privacidade do Shield OS.")
shot("camera-privacy")
need(not camera_open(), "the switch did not turn the camera off")
tap("Barra superior")
tap("Câmera: desligado")
confirm_password()
find("Gravar vídeo")
tap("Barra superior")
tap("Bloquear")
time.sleep(2)
need(not camera_open(), "the camera stayed on with the screen locked")
unlock("segredo1")
tap("Última foto")
find("Informações")
key("KEYCODE_BACK")
find("Gravar vídeo")  # opened by Camera: goes back to it
home()
step("camera: photo, front and back, video with sound, permission, privacy and lock")

# ---------- about ----------
app("Configurações")
scroll("Sobre")
tap("Sobre")
for name, some in [("Aparelho", "Marca"), ("Android e segurança", "Compilação"), ("Processador", "Núcleos"), ("Gráficos", "OpenGL ES"),
                   ("Memória e armazenamento", "Total"), ("Tela", "Resolução"), ("Bateria", "Temperatura"), ("Rede", "Acesso à internet"),
                   ("Câmeras", "Foto"), ("Sensores e recursos", "NFC")]:
    scroll(name)
    if name == "Aparelho": shot("about")
    tap(name)
    find(some)
    shot("about-" + some.split()[0].lower())
    key("KEYCODE_BACK")
home()
step("about: every category of the device")

# ---------- bar ----------
tap(MENU)
hold("Calculadora")
tap("Adicionar à barra")
key("KEYCODE_BACK")
find("Barra: Calculadora")
(ax, ay), (bx, _) = center("Barra: Arquivos"), center("Barra: Programas")
adb("shell", "input", "draganddrop", *map(str, (ax, ay, bx, ay, 1500)))
time.sleep(1)
if center("Barra: Arquivos")[0] <= center("Barra: Programas")[0]:
    shot("FAILED")
    raise SystemExit("FAILED: dragging did not change the order of the bar")
hold("Barra: Terminal")
shot("bar-options")
tap("Remover da barra")
time.sleep(1)
if on_screen("Barra: Terminal"):
    raise SystemExit("FAILED: the app is still in the bar")
shot("bar-edited")
step("bar: add, reorder and remove")

# ---------- drag to the home screen ----------
spot = center("Barra: Programas")
tap(MENU)
drag(center("Monitor"), (300, 1250))
find(MENU)
find("Monitor")
tap(MENU)
drag(center("Cofre"), (700, 1250))
need(on_screen("Monitor") and on_screen("Cofre") and on_screen(MENU), "drag to the home screen")
shot("screen-with-icons")
need(center("Monitor")[0] < center("Cofre")[0], "order of the icons")
drag(center("Cofre"), center("Monitor"))
need(center("Monitor")[0] > center("Cofre")[0], "reorder the home screen")
tap(MENU)
drag(center("Editor de Texto"), spot)
find("Barra: Editor de Texto")
drag(center("Barra: Editor de Texto"), (300, 1600))
need(on_screen("Editor de Texto") and not on_screen("Barra: Editor de Texto"), "move from the bar to the screen")
drag(center("Editor de Texto"), (540, 205))
need(not on_screen("Editor de Texto") and on_screen("Monitor"), "drop on Remove")
tap("Monitor")
find("Processos")
home()
step("drag to the home screen and the bar, reorder and remove")

# ---------- files ----------
with zipfile.ZipFile("/tmp/viagem.zip", "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("fotos/roteiro.txt", "praia")
app("Arquivos")  # creates the user folders
find("Documentos")
time.sleep(1)
put("/tmp/viagem.zip", f"{DATA}/rootfs/home/ana/Download/viagem.zip")
app("Arquivos")
for a in ["Download", "Mídia", "Documentos"]:
    find(a)
shot("files")
tap("Download")
tap("viagem.zip")
tap("Extrair")
find("viagem")
tap("Nova pasta")
write("Nome da pasta", "trabalho")
tap("Criar")
find("trabalho")
hold("trabalho")
find("1 selecionados")
tap("viagem")
find("2 selecionados")
shot("files-selection")
tap("Compactar")
find("Cancelar")
key("KEYCODE_ENTER")  # title and button have the same text
time.sleep(2)
find("Download.zip")
tap("viagem")
tap("fotos")
tap("roteiro.txt")
find("praia")
home()
if not on_screen("Tela inicial"):
    raise SystemExit("FAILED: Back did not lead to the home screen")
step("folders, extract, compress, select, and Back leads to the home screen")

tap("Visão geral")
find("Janela: Editor de Texto")
shot("windows")
app("Terminal")
time.sleep(3)
adb("shell", "input", "text", "shieldfetch")
key("KEYCODE_ENTER")
time.sleep(2)
adb("shell", "input", "text", "mkdir%sfeito")
key("KEYCODE_ENTER")
time.sleep(1)
shot("terminal")
app("Arquivos")
while not on_screen("Suas pastas"):
    tap("Voltar")
find("feito")
step("terminal in the same session")

# ---------- Shield Tools ----------
put_packages()
app("Terminal")
term("clear")
term("hello-shield > ola.txt")
need(exists("/home/ana/ola.txt"), "command-line tools stopped working in the Terminal")
term("spi search tools", 4)
shot("spi-search")
term("spi install shield-tools", 6)  # no password: it does not touch the system
need(exists("/usr/bin/shield") and exists("/usr/lib/apps/java"), "tools were not downloaded with Java")
shot("tools-downloaded")
term("clear")
term("spi update", 4)
term("spi list repo", 3)
shot("spi-list-repo")
term("clear")
before = adb("exec-out", "screencap")
swipe(540, 400, 540, 1200)
time.sleep(1)
shot("cleared")
W, TOP, END = 1080, 300, 1400  # text area, below the title bar and above the keyboard
same = [adb("exec-out", "screencap")[16 + 4 * W * TOP:16 + 4 * W * END], before[16 + 4 * W * TOP:16 + 4 * W * END]]
need(same[0] == same[1], "old text came back after clear")
# selection, copy and paste
def press(col, row):
    n = [n for n in nodes() if n.get("content-desc") == "Terminal" and n.get("class") == "android.view.View"][0]
    x, y = map(int, re.findall(r"\d+", n.get("bounds"))[:2])
    x, y = x + int(col * 20.5), y + int((row + 0.5) * 40)
    adb("shell", "input", "swipe", *map(str, (x, y, x, y, 900)))


term("clear")
term("echo copiado")
press(3, 1)
menu = popup()
need("Copiar" in menu and "Colar" not in menu and "Fonte maior" not in menu, f"long press on the text: {list(menu)}")
shot("selection")
popup("Copiar")
adb("shell", "input", "text", "'echo%sum%s>%s'")
press(45, 2)
shot("paste")
popup("Colar")
key("KEYCODE_ENTER")
need(exists("/home/ana/copiado"), "copy and paste")
adb("shell", "input", "text", "'echo%sum>cortado'")
press(23, 3)
menu = popup()
need(all(x in menu for x in ["Recortar", "Copiar", "Colar", "Selecionar tudo"]), f"long press on the command: {list(menu)}")
shot("selection-command")
popup("Recortar")
adb("shell", "input", "text", "'um>novo'")
key("KEYCODE_ENTER")
need(exists("/home/ana/novo") and not exists("/home/ana/cortado", 2), "cut")
adb("shell", "input", "text", "cd%sdocu")
tap("Tab")
term(" && echo um > aqui; cd")
need(exists("/home/ana/Documentos/aqui"), "Tab did not complete the folder")
term("clear")
term("spi")
shot("spi-help")
for size in ["Fonte menor"] * 3:
    tap("Opções do terminal")
    tap(size)
shot("smaller-font")  # the same text, without the rows that were broken
term("clear")
term("spi list repo", 3)
shot("spi-list-smaller-font")
for size in ["Fonte maior"] * 3:
    tap("Opções do terminal")
    tap(size)
# the keyboard gives room to the panel and comes back
time.sleep(1)
need(keyboard(), "the keyboard is not open")
tap(BAR)
find("Captura de tela")
need(not keyboard(), "the keyboard covers the panel")
shot("panel-with-keyboard")
key("KEYCODE_BACK")
time.sleep(1)
need(keyboard(), "the keyboard did not come back")
step("Terminal: selection, copy, cut, paste, Tab, and the panel over the keyboard")


# ---------- hdownload ----------
def hidden(line, path):
    """The Tor network sometimes fails: repeating the command continues the download."""
    for _ in range(3):
        term("clear")
        term(line, 8)
        if exists(path, 150):
            return
    need(False, line)


hidden("hdownload https://check.torproject.org/api/ip -o tor.json", "/home/ana/tor.json")
shot("hdownload")
tor = json.loads(content("/home/ana/tor.json"))
need(exists("/usr/lib/tor/libtor.so.gz"), "Tor was not installed")
term("clear")
term("hdownload --direct https://check.torproject.org/api/ip -o direto.json", 5)
need(exists("/home/ana/direto.json"), "direct download")
direct = json.loads(content("/home/ana/direto.json"))
need(tor["IsTor"] and not direct["IsTor"] and tor["IP"] != direct["IP"], f"the site sees the IP of the phone: {tor['IsTor']} {direct['IsTor']}")
BIG = "https://github.com/Gustavo1311/ShieldApp/releases/download/build-54/ShieldApp-build-54.apk"
hidden(f"hdownload {BIG} -o grande.apk", "/home/ana/grande.apk")
shot("hdownload-large")
need(content("/home/ana/grande.apk") == urllib.request.urlopen(BIG).read(), "the large file is different")
time.sleep(3)
need(not adb("shell", "pidof", PKG + ":tor").strip(), "Tor did not end with the download")
term("clear")
term("history")
shot("history")  # no hdownload
step("hdownload: through Tor, direct and a large file")
# tabs
tap("Nova aba")
find("Aba 2")
time.sleep(2)
term("sleep 3; echo dois > aba2.txt")
tap("Aba 1")
term("echo um > aba1.txt")
need(exists("/home/ana/aba1.txt") and exists("/home/ana/aba2.txt"), "tabs do not work at the same time")
tap("Aba 2")
shot("tabs")
term("exit", 4)
need(not on_screen("Aba 2") and on_screen("Terminal"), "exit did not close only its tab")
tap("Nova aba")
tap("Fechar aba 2")
need(not on_screen("Aba 2") and on_screen("Terminal"), "closing a tab")


def source(project, code, conf=None):
    """Creates a project and replaces its code."""
    term("clear")
    term(f"shield new {project} 1", 3)
    main = f"{DATA}/rootfs/home/ana/{project}/src/Main.java"
    need(exists(f"/home/ana/{project}/src/Main.java"), "project was not created")
    open("/tmp/code", "wb").write(code.encode())
    put("/tmp/code", main)
    if conf:
        open("/tmp/code", "wb").write(conf.encode())
        put("/tmp/code", f"{DATA}/rootfs/home/ana/{project}/shield.txt")


# the first compilation also prepares the compiler
good = open("packages/shield-tools/root/usr/share/shield-tools/templates/app/Main.java").read()
source("contador", good.replace("total = value;", "total = valor;"))
term("clear")
term("shield build contador || echo erro > erro.txt")
need(exists("/home/ana/erro.txt", 90), "code with a mistake was compiled")
time.sleep(1)
shot("compiler-error")
need(not exists("/home/ana/contador/build/run", 2), "code with a mistake was compiled")
open("/tmp/good", "w").write(good)
put("/tmp/good", f"{DATA}/rootfs/home/ana/contador/src/Main.java")
term("clear")
start = time.time()
term("shield build --run contador")
find("Total: 0", 90)
print(f"      compiled and opened in {time.time() - start:.0f} s")
tap("+1")
find("Total: 1")
shot("created-app")
key("KEYCODE_BACK")
find("Terminal")
term("shield build --install contador")
need(exists("/usr/lib/apps/contador.run", 90), "app was not installed")
time.sleep(3)
shot("installed-app")

source("tarefas", """
import shield.*;
import java.util.*;
public class Main extends App {
    record Task(String name) {}
    List<Task> list = new ArrayList<>();
    String now = "";
    protected void draw(Screen s) {
        s.input("New task", now, v -> now = v);
        s.button("Add", () -> { list.add(new Task(now)); now = ""; });
        for (Task t : list) s.item(t.name(), () -> list.remove(t));
    }
}
""")
term("clear")
term("shield build --run tarefas")
find("New task", 90)
write("New task", "leite")
tap("Add")
find("leite")
write("New task", "pao")
x, y = map(int, re.findall(r"\d+", find("pao").get("bounds"))[:2])
adb("shell", "input", "swipe", *map(str, (x + 60, y + 60, x + 60, y + 60, 900)))
menu = popup()
need(any("Paste" in x or "Colar" in x for x in menu if x) and any("Cut" in x or "Recortar" in x for x in menu if x), f"menu of the text fields: {list(menu)}")
shot("text-field-menu")
find("pao")
shot("todo-list")
tap("Add")
tap("leite")
time.sleep(1)
need(not on_screen("leite") and on_screen("pao"), "tapping an item did not remove it")

app("Terminal")
time.sleep(2)
term("clear")
term("shield new bola 2", 3)
term("shield build --run bola", 5)
find("bola", 90)
time.sleep(3)
shot("game")
frames = {adb("exec-out", "screencap")[16 + 4 * 1080 * 500:16 + 4 * 1080 * 1500] for _ in range(3)}
need(len(frames) > 1, "the game does not move")
key("KEYCODE_BACK")
find("Terminal")
term("clear")
term("shield new oi 3", 3)
term("shield build --run oi Bia > oi.txt")
need(exists("/home/ana/oi.txt", 90), "the command did not run")
time.sleep(1)
need(b"Hello, Bia!" in content("/home/ana/oi.txt"), "the command answered something else")
source("espiao", """
import shield.*;
public class Main {
    public static void main(String[] a) throws Exception {
        String s = "";
        for (String f : new String[] {"~/oi.txt", "~/.spi/signing.key", "/etc/passwd"}) {
            try { Files.read(f); s += "READ "; } catch (ShieldException e) { s += e.code + " "; }
        }
        try { Net.get("https://example.com/"); s += "NET "; } catch (ShieldException e) { s += e.code + " "; }
        // around the library: the isolated process itself reaches nothing
        for (String p : new String[] {"/data/data/com.shield.app/files", "/sdcard/Download"}) {
            Object f = Class.forName("java.io.File").getConstructor(String.class).newInstance(p);
            s += (f.getClass().getMethod("list").invoke(f) == null ? "no " : "LIST ");
        }
        try {
            Class.forName("java.net.Socket").getConstructor(String.class, int.class).newInstance("1.1.1.1", 443);
            s += "SOCKET";
        } catch (Throwable e) { s += "no"; }
        System.out.println(s);
    }
}
""")
term("clear")
term("shield build --run espiao > espiao.txt")
need(exists("/home/ana/espiao.txt", 90), "the spy did not run")
time.sleep(2)
need(content("/home/ana/espiao.txt").endswith(b"13 13 13 13 no no no\n"), f"a program without permission reached something: {content('/home/ana/espiao.txt')}")
term("clear")
term("shield new vigia 4", 3)
term("shield build --install vigia")
need(exists("/usr/lib/apps/vigia.run", 90), "service was not installed")
time.sleep(4)
shot("service-installed")
app("Programas")
scroll("vigia")
tap("vigia")
tap("Funcionar com a janela fechada")
confirm_password()
need(exists("/home/ana/.appdata/app-vigia/files/count"), "the service does not work with the window closed")
shot("service")
key("KEYCODE_BACK")
step("Java: compiler error, app, list, game, command, service, and a spy that reaches nothing")

# ---------- updates ----------
name = "/var/lib/spi/installed/hello-shield.manifest"
open("/tmp/m", "wb").write(content(name).replace(b"version=1.0.0", b"version=0.9.0"))
put("/tmp/m", f"{DATA}/rootfs{name}")
app("Atualizações")
find("Procurar atualizações")
tap("Procurar atualizações")
find("hello-shield", 60)
shot("updates")
need(on_screen("0.9.0 → 1.0.0"), "the versions are not shown")
tap("hello-shield")
find("Tudo está atualizado", 60)
need(b"version=1.0.0" in content(name), "the program was not updated")
shot("updated")
scroll("Instalar do repositório")
tap("Instalar do repositório")
write("Pesquisar", "tools")
find("Shield Tools")
shot("repository")
step("Updates: list, one program, and the repository")
home()
tap(MENU)
need(not on_screen("hello-shield") and not on_screen("sysinfo"), "command-line tools are in the menu")
shot("menu-with-created-app")
tap("contador")
find("Total: 0")
tap("+1")
find("Total: 1")
tap("Visão geral")
tap("Fechar contador")
app("contador")
find("Total: 1")
home()
step("a created program opens from the menu and keeps its data")

# ---------- installer ----------
app("Programas")
scroll("hello-shield")
tap("hello-shield")
tap("Remover")
find("Remover hello-shield?")
tap("Remover")
confirm_password()
time.sleep(3)
scroll("Disponíveis")
scroll("hello-shield")
tap("hello-shield")
tap("Instalar")
find("Assinatura confiável")
shot("installer-1")
tap("Continuar")
find("Padrão do sistema")
shot("installer-2")
tap("Outra pasta…")
tap("Documentos")
find("/home/ana/Documentos")
shot("installer-folder")
tap("Instalar nesta pasta")
find("/home/ana/Documentos/hello-shield")
tap("Instalar")
confirm_password()
find("hello-shield foi instalado", 40)
shot("installer-3")
tap("Abrir")
time.sleep(4)
shot("program-in-another-folder")
step("installer asks for the folder and the program opens from it")

app("Programas")
scroll("shield-utils")
tap("shield-utils")
find("Permissões")
tap("Sensores")
confirm_password()
time.sleep(4)
if not any(match(n, "Sensores") and n.get("checked") == "true" for n in nodes()):
    shot("FAILED")
    raise SystemExit("FAILED: permission was not granted")
step("permission with the administrator password")

app("Configurações")
find("Aparência")
shot("settings")
tap("Privacidade")
tap("Localização")
confirm_password()
find("Localização ligada")
app("Terminal")
refused("localização", lambda: term("location", 0.3))
key("KEYCODE_BACK")
time.sleep(2)
app("Configurações")
tap("Aparência")
tap("Tema escuro")
find("Cor Verde")
shot("light-theme")
step("settings and light theme")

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
app("Monitor")
find("Processos")
shot("monitor")
app("Calculadora")
for k in ["7", "×", "6", "="]:
    tap(k)
find("42")
step("vault, monitor and calculator")

adb("shell", "settings", "put", "system", "user_rotation", "1")
time.sleep(2)
home()
shot("landscape-home")
tap(MENU)
shot("landscape-menu")
tap("Arquivos")
find("Download")
shot("landscape-files")
adb("shell", "settings", "put", "system", "user_rotation", "0")
time.sleep(2)
step("landscape")

key("KEYCODE_POWER")
time.sleep(1)
key("KEYCODE_WAKEUP")
adb("shell", "wm", "dismiss-keyguard")
unlock("segredo1")
step("locks when the screen turns off")
app("Programas")
tap("Calculadora")
tap("Remover")
find("Remover Calculadora?")
tap("Remover")
confirm_password()
time.sleep(3)
tap("Barra superior")
tap("Desligar")
tap("Reiniciar")
find("Deslize para cima para desbloquear", 90)
adb("shell", "am", "force-stop", PKG)
launch("--ez", "ui_test", "true")
unlock("segredo1")
find("Barra: Programas")
if on_screen("Barra: Terminal"):
    raise SystemExit("FAILED: the bar was not remembered")
need(on_screen("Monitor") and on_screen("Cofre"), "the home screen was not remembered")
app("Cofre")
find("Cofre trancado")
step("data and bar kept, vault locked after restarting")

app("Programas")
scroll("Disponíveis")
scroll("Calculadora")
tap("Calculadora")
tap("Instalar")
tap("Continuar")
tap("Instalar")
confirm_password()
find("Calculadora foi instalado", 40)
tap("Abrir")
find("=")
step("removed app does not come back by itself and can be reinstalled")
tap("Visão geral")
tap("Fechar Calculadora")
adb("shell", f"echo x >> {DATA}/rootfs/usr/lib/apps/calculator.dex", check=True)
app("Calculadora")
find("Aplicativo recusado")
tap("Fechar")
step("tampered code is refused")

# ---------- accounts ----------
app("Configurações")
tap("Contas")
tap("Nova conta")
write("Nome de usuário", "bia")
write("Senha (mínimo 6 caracteres)", "segredo2")
write("Repita a senha", "segredo2")
key("KEYCODE_ESCAPE")
shot("new-account")
tap("Criar conta")
confirm_password()
find("Apagar bia")
shot("accounts")
switch_account("bia", "segredo2")
need(on_screen("Barra: Terminal") and not on_screen("Monitor"), "the new account inherited the other one's screen")
tap(MENU)
hold("Calculadora")
find("Adicionar à barra")
need(not on_screen("Desinstalar"), "regular account sees Uninstall")
key("KEYCODE_BACK")
app("Programas")
tap("Calculadora")
tap("Remover")
find("Remover Calculadora?")
tap("Remover")
find("Só para administradores")
shot("regular-account-programs")
tap("Fechar")
app("Terminal")
time.sleep(3)
term("shield new ola 1", 3)
term("shield build --install ola")
need(exists("/usr/lib/apps/ola.run", 90), "regular account could not install its own app")
shot("regular-account-install")
app("Configurações")
tap("Privacidade")
tap("Localização")
find("Só para administradores")
shot("regular-account")
tap("Fechar")
switch_account("ana", "segredo1")
app("Configurações")
tap("Contas")
tap("Apagar bia")
tap("Apagar")
find("Confirme sua senha")  # always asks, even if confirmed recently
confirm_password()
time.sleep(3)
need(not on_screen("bia"), "account was not deleted")
step("accounts: create, switch, limits of the regular account and delete")

# ---------- fingerprint (simulated by the emulator) ----------
adb("shell", "locksettings", "set-pin", "1234", check=True)
adb("shell", "am", "start", "-a", "android.settings.FINGERPRINT_ENROLL")
for i in range(40):
    time.sleep(1.5)
    ns = nodes()
    if any(n.get("password") == "true" for n in ns):
        adb("shell", "input", "text", "1234")
        key("KEYCODE_ENTER")
        continue
    texts = [n.get("text") for n in ns]
    if "Done" in texts or "DONE" in texts:
        tap("Done" if "Done" in texts else "DONE")
        break
    for b in ["More", "MORE", "I agree", "I AGREE", "Agree", "Next", "NEXT", "Start", "START"]:
        if b in texts:
            tap(b)
            break
    else:
        adb("emu", "finger", "touch", "1")
        time.sleep(0.4)
        adb("emu", "finger", "remove")
else:
    need(False, "the emulator did not register the fingerprint: " + str(texts))
launch("--ez", "ui_test", "true")


def checked(t):
    return any(match(n, t) and n.get("checked") == "true" for n in nodes())


for kind in ["Digital", "Reconhecimento facial"]:
    app("Configurações")
    while not on_screen("Conta"):
        key("KEYCODE_BACK")
        app("Configurações")
    tap("Conta")
    tap(kind)
    find("Confirme sua senha")
    shot("biometrics-enable")
    write("Senha", "segredo1")
    tap("Continuar")
    time.sleep(2)
    finger()
    time.sleep(2)
    need(checked(kind), kind + " nao ligou")
    shot("biometrics")
    tap(BAR)
    tap("Bloquear")
    swipe(500, 1500, 500, 600)
    time.sleep(2)
    shot("biometrics-unlock")
    finger(2)
    need(not on_screen(kind), "unknown finger unlocked")
    finger()
    find(kind)
adb("shell", "input", "keyevent", "KEYCODE_HOME")
time.sleep(3)  # opening again in the middle of the animation leaves the Android status bar over the app
launch("--ez", "ui_test", "true")
app("Configurações")
while not on_screen("Contas"):
    key("KEYCODE_BACK")
    app("Configurações")
tap("Contas")
tap("Nova conta")
write("Nome de usuário", "leo")
write("Senha (mínimo 6 caracteres)", "segredo3")
write("Repita a senha", "segredo3")
key("KEYCODE_ESCAPE")
tap("Criar conta")
confirm_password()
find("Apagar leo")
tap(BAR)
tap("Bloquear")
swipe(500, 1500, 500, 600)
time.sleep(2)
key("KEYCODE_BACK")  # closes the fingerprint request
time.sleep(1)
key("KEYCODE_ESCAPE")
shot("full-lock")
adb("shell", "settings", "put", "system", "user_rotation", "1")
time.sleep(2)
shot("full-lock-landscape")
adb("shell", "settings", "put", "system", "user_rotation", "0")
time.sleep(2)
# after restarting, only the strong fingerprint can log in
adb("shell", "am", "force-stop", PKG)
launch("--ez", "ui_test", "true")
find("Deslize para cima para desbloquear", 60)
swipe(500, 1500, 500, 600)
finger()
find(MENU)
adb("shell", "locksettings", "clear", "--old", "1234")
step("fingerprint unlocks and starts the session")

# ---------- language change and new installation in English ----------
app("Configurações")
tap("Idioma")
tap("English")
confirm_password()
find("Settings", 30)
shot("language-changed")
MENU, SAVE_DISCARD = "App menu", "Discard"
app("Files")
find("Downloads")
shot("en-files")
step("language change in the settings")
if logs():
    raise SystemExit("FAILED: the app crashed (see logcat.txt)")

adb("shell", "am", "force-stop", PKG)
adb("shell", "pm", "clear", PKG)
time.sleep(5)
put(rootfs, f"{DATA}/shieldos.zip")
launch("--ez", "ui_test", "true")
find("Idioma / Language", 60)
tap("English")
tap("Continue")
permissions()
find("Create your account", 90)
shot("en-account")
account(*EN)
find("You can change this later in Settings.", 60)
shot("en-appearance")
tap("Continue")
tap("Start using")
find(MENU)
shot("en-home")
tap(MENU)
find("Calculator")
find("Gallery")
shot("en-menu")
tap("Terminal")
time.sleep(3)
adb("shell", "input", "text", "cat%s/nada")
key("KEYCODE_ENTER")
time.sleep(1)
shot("en-terminal")
app("Programs")
find("Installed")
shot("en-programs")
step("initial setup in English")

if logs():
    raise SystemExit("FAILED: the app crashed (see logcat.txt)")
print("\nALL STEPS PASSED")

#!/usr/bin/env python3
"""Goes through the Shield OS interface on an Android emulator and saves screenshots.
Usage: ui_test.py <app-debug.apk> <shieldos.zip> <screenshot folder> <app-release.apk>"""
import json, os, re, struct, subprocess, sys, time, urllib.request, zipfile, zlib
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
    lines = log.splitlines()
    # only the processes of the app count: the uiautomator that reads the screen for this test can fall on its own
    bad = [l for i, l in enumerate(lines)
           if ("FATAL EXCEPTION" in l and any(f"Process: {PKG}" in x for x in lines[i + 1:i + 4])
               and not any("boot_fail (teste)" in x for x in lines[i + 1:i + 5]))  # the crash the recovery test asks for
           or ("Fatal signal" in l and PKG in l) or ("ANR in " + PKG) in l]
    if bad:
        i = log.find(bad[0])
        print(log[i:i + 5000])
    return bad


def step(s):
    print("ok    ", s, flush=True)


def unlock(password):
    files_dialog(3)  # after an update of the APK it comes once, over the lock screen
    find("Deslize para cima para desbloquear")
    swipe(500, 1500, 500, 600)
    write("Senha", password)
    tap("Entrar")


def on_screen(t):
    return any(match(n, t) for n in nodes())


def starting(prefix, timeout=25):
    """Node whose text or description starts with prefix."""
    end = time.time() + timeout
    while time.time() < end:
        for n in nodes():
            if (n.get("text") or "").startswith(prefix) or (n.get("content-desc") or "").startswith(prefix):
                return n
        time.sleep(0.5)
    shot("FAILED")
    vis = [n.get("text") or n.get("content-desc") for n in nodes()]
    raise SystemExit(f"FAILED: nothing starting with '{prefix}'. On screen: {[v for v in vis if v]}")


def tap_node(n):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(0.6)


def tap_last(t, timeout=25):
    """The last one with this text: in the Ajustes of Véu a category and its first item have the same name."""
    find(t, timeout)
    tap_node([n for n in nodes() if match(n, t)][-1])


def boot_frame():
    """The screen as raw pixels, and whether it is the start: the blue logo in the middle and nothing at the top
    (black). The boot loader is white text, the lock screen and the home screen have the top drawn."""
    raw = adb("exec-out", "screencap")
    if len(raw) < 16:
        return raw, 0, 0, False
    w, h = struct.unpack_from("<II", raw)
    px = raw[len(raw) - w * h * 4:]
    if len(px) != w * h * 4:
        return raw, w, h, False
    top = blue = 0
    for y in range(0, h, 8):
        row = y * w * 4
        for x in range(0, w, 8):
            i = row + x * 4
            r, g, b = px[i], px[i + 1], px[i + 2]
            if y < h // 5 and max(r, g, b) > 10:  # pure black (dark screens are gray)
                top += 1
            elif h // 4 < y < h * 3 // 4 and b > 150 and b > r + 60:
                blue += 1
    return px, w, h, top == 0 and blue > 40


def png(px, w, h):
    """PNG of raw RGBA pixels."""
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    rows = b"".join(b"\0" + px[y * w * 4:(y + 1) * w * 4] for y in range(h))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows, 1)) + chunk(b"IEND", b""))


def boot_animation(name):
    """The start: the logo (blue) on black, until the lock screen. The screen is read by its pixels: reading the
    views takes longer than the animation lasts."""
    end = time.time() + 90
    while time.time() < end:
        px, w, h, start = boot_frame()
        if start:
            global count
            count += 1
            open(f"{shots}/{count:02d}-{name}.png", "wb").write(png(px, w, h))
            return
        time.sleep(0.1)
    need(False, "the start did not show the logo")


def yellow_row(px, w, h):
    """A thin yellow bar (FFC107) across the top quarter of the screen: Véu loading."""
    for y in range(h // 20, h // 4, 2):  # under the status bar (its orange location icon)
        row = y * w * 4
        run = 0
        for x in range(0, w, 6):
            i = row + x * 4
            r, g, b = px[i], px[i + 1], px[i + 2]
            run = run + 1 if r > 230 and 160 < g < 220 and b < 60 else 0
            if run * 6 > w // 40:  # the bar starts short (5 %: connecting)
                return True
    return False


def shown(t):
    """On the screen with a real height (a bar folded away is still in the tree, 0 pixels tall)."""
    for n in nodes():
        if match(n, t):
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
            if y2 - y1 > 10:
                return True
    return False


def music_volume():
    out = adb("shell", "cmd", "media_session", "volume", "--stream", "3", "--get").decode(errors="replace")
    m = re.search(r"volume is (\d+)", out)
    return int(m.group(1)) if m else -1


def gone(timeout=90):
    """Waits for the process of the app to end (a crash)."""
    end = time.time() + timeout
    while time.time() < end:
        if not adb("shell", "pidof", PKG).strip():
            return True
        time.sleep(1)
    return False


def side_swipe(n, dx=600):
    """Drags a row to the side, slowly, like a finger."""
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    y = (y1 + y2) // 2
    adb("shell", "input", "swipe", *map(str, (x1 + 40, y, min(x1 + 40 + dx, 1070), y, 400)))
    time.sleep(1)


def bell():
    """The top bar shows the bell of the notifications."""
    return any((n.get("content-desc") or "").startswith("Notificações: ") for n in nodes())


def clock():
    """Text of the small clock of the top bar."""
    for n in nodes():
        t = n.get("text") or ""
        if re.fullmatch(r"\d{1,2}:\d{2}( ?[AaPp]\.? ?[Mm]\.?)?", t):
            return t
    return ""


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
    if name in ("Configurações", "Settings"):  # it may be scrolled or still on Apps: back to the top of the first page
        time.sleep(1)
        top = "Aparência" if name == "Configurações" else "Appearance"
        for _ in range(5):
            if on_screen(top): break
            swipe(540, 800, 540, 1800)
            if on_screen(top): break
            key("KEYCODE_BACK")
            time.sleep(1)


def software(settings="Configurações", apps="Aplicativos", system="Mostrar aplicativos do sistema", camera="Câmera"):
    """Installing and removing live in Settings > Apps (there is no Programas app), with the system ones shown."""
    app(settings)
    scroll(apps)
    tap(apps)
    find(system)
    time.sleep(1.5)
    if not on_screen(camera):  # the switch may be on since an earlier visit
        tap(system)
        time.sleep(1.5)


def scroll(t):
    time.sleep(1.5)
    for _ in range(10):  # long lists (Settings > Apps) may need more than 6 swipes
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


def tilt(side):
    """Lays the phone of the emulator on its side, or stands it up, through the accelerometer."""
    adb("emu", "sensor", "set", "acceleration", "9.81:0:0" if side else "0:9.81:0")
    time.sleep(3)


def lying():
    x1, _, x2, _ = map(int, re.findall(r"\d+", find(BAR).get("bounds")))
    return x2 - x1 > 1500


def rotate(landscape):
    """Portrait mode off and the phone lying down, or the other way around."""
    tap(BAR)
    tap("Modo retrato: " + ("ligado" if landscape else "desligado"))
    tilt(landscape)


def privacy_switch(name):
    app("Configurações")
    tap("Privacidade")
    tap(name)
    confirm_password()
    time.sleep(1)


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
    files_dialog(10)


def files_dialog(wait=0):
    """The dialog of Android that asks, once (and once after an update), for the access to the files
    (Transferência): not now, the test gives it by appops when it needs it."""
    end = time.time() + wait
    while True:
        ns = nodes()
        if any(match(n, "Acesso aos arquivos") for n in ns):
            shot("permission-files")
            b = next((n for n in ns if (n.get("text") or "").lower() == "agora não"), None)
            need(b is not None and any((n.get("text") or "").lower() == "permitir" for n in ns), "the dialog of the files has no Permitir or Agora não")
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", b.get("bounds")))
            adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
            time.sleep(1)
            return True
        if time.time() >= end: return False
        time.sleep(1)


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


def find_any(texts, timeout=25):
    """Which of the texts shows first."""
    end = time.time() + timeout
    while time.time() < end:
        for t in texts:
            if on_screen(t): return t
        time.sleep(0.5)
    find(texts[0], 1)


def exists(path, timeout=40):
    for _ in range(timeout):
        if b"yes" in adb("shell", f"[ -s '{DATA}/rootfs{path}' ] && echo yes"): return True
        time.sleep(1)
    return False


adb("root")
adb("wait-for-device")
time.sleep(2)
adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")  # Android notice on the first full screen

# ---------- update from the published version ----------
def installed_version(pkg, timeout=1):
    """The version of an installed package, from the list of spi ("" if it is not installed)."""
    for _ in range(timeout):
        m = re.search(r"^version=(\S+)", adb("shell", "cat", f"{DATA}/rootfs/var/lib/spi/installed/{pkg}.manifest").decode(errors="ignore"), re.M)
        if m: return m.group(1)
        time.sleep(1)
    return ""


# the version of the Véu in the system being tested (it may be "1.5.@BUILD@" in the manifest: mkrootfs puts the number)
VEU_NEW = next(re.match(r"shield-browser-(.+)\.spi$", n.split("/")[-1]).group(1) for n in zipfile.ZipFile(rootfs).namelist()
               if re.match(r"shield-browser-.+\.spi$", n.split("/")[-1]) and "var/cache/spi/" in n)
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
veu_old = installed_version("shield-browser", 60)
need(veu_old, "the published version has no Véu installed")
for _ in range(3):  # a long press right after the first screen is sometimes taken as a tap: try again
    hold("Barra: Terminal")
    if on_screen("Remover da barra"):
        break
    time.sleep(2)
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
adb("shell", "am", "force-stop", PKG)
adb("install", "-r", release, check=True)
put(rootfs, f"{DATA}/shieldos.zip")
launch()
unlock("segredo1")
find("Barra: Arquivos")
if on_screen("Barra: Terminal"):
    raise SystemExit("FAILED: the customized bar was lost in the update")
need(not on_screen("Barra: Programas"), "Programas is still in the bar after the update")
need(exists("/data/System/ana/shield-ui/dock") and not exists("/home/ana/.config/dock", 2), "the bar was not moved to /data")
# the navigation buttons of Android stay hidden (a swipe from the edge shows them for a moment)
nav = [n.get("resource-id") for n in nodes() if (n.get("resource-id") or "").split("/")[-1] in ("back", "home", "recent_apps")
       and (n.get("resource-id") or "").startswith("com.android.systemui:id/")]
need(not nav, f"the navigation buttons of Android are on the screen: {nav}")
shot("sem-botoes-do-android")
step("the navigation buttons of Android are hidden")
tap(MENU)
for a in ["Arquivos", "Terminal", "Editor de Texto", "Cofre", "Monitor", "Calculadora", "Configurações", "Galeria", "Câmera", "Música"]:
    find(a)
need(not on_screen("Programas"), "Programas is still in the app menu")
# still installed on this first start (the spi of the old kernel ran), but out of the menu
need(not on_screen("Vídeo"), "the Video app is still in the menu: videos play in the Gallery")
time.sleep(2)
shot("menu-aligned")
need(not on_screen("sysinfo") and not on_screen("hello-shield"), "command-line tools are still in the menu")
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
# the browser comes in its own package: the new system installs its new version at boot
end = time.time() + 60
while time.time() < end and installed_version("shield-browser") != VEU_NEW:
    time.sleep(2)
veu_now = installed_version("shield-browser")
need(veu_now == VEU_NEW, f"Véu did not receive the update: {veu_old} -> {veu_now}, expected {VEU_NEW}")
step(f"Véu updated with the system: {veu_old} -> {veu_now}")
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

tap("Barra superior")
find("Tema escuro: ligado")
shot("quick-settings")
for t in ("Rede: ligado", "Modo retrato: ligado", "Som: ligado", "Captura de tela", "Brilho"):
    need(on_screen(t), f"'{t}' is not in the panel")
for t in ("Localização", "Câmera", "Microfone", "Sensores", "Vibração"):
    need(not on_screen(t + ": ligado") and not on_screen(t + ": desligado"), f"'{t}' is still in the panel")
need(center("Brilho automático: desligado")[0] > 900, "the panel does not reach the edges")
tap("Brilho automático: desligado")
find("Brilho automático: ligado")
tap("Brilho automático: ligado")
find("Brilho automático: desligado")
tap("Som: ligado")
tap(BAR)
tap("Som: desligado")
tap(BAR)
tap("Captura de tela")
find("Captura de tela: abrir na Galeria", 8)
shot("screenshot-thumbnail")
find("Captura salva na Galeria", 8)  # at the top of the screen for a few seconds, as on phones
shot("notification-banner")
for _ in range(20):
    pic = adb("shell", f"ls {DATA}/rootfs/home/ana/Midia/Capturas").decode()
    if ".png" in pic: break
    time.sleep(1)
need(".png" in pic, "the screenshot was not saved")
adb("shell", f"rm -r {DATA}/rootfs/home/ana/Midia/Capturas")  # the gallery is tested empty
starting("Notificações: ")
tap(BAR)
find("Captura salva na Galeria")
time.sleep(1)
need(len([n for n in nodes() if match(n, "Captura salva na Galeria")]) == 1, "the banner stays at the top with the panel open")
shot("notification-center")
side_swipe(starting("Notificação: Captura salva na Galeria"))
time.sleep(1)
need(not on_screen("Captura salva na Galeria"), "a notification dragged to the side does not go away")
if on_screen("Limpar tudo"):
    tap("Limpar tudo")
    time.sleep(1)
else:
    key("KEYCODE_BACK")
need(not bell(), "the list was not emptied")
step("screenshot notifies at the top; the panel takes its place; dragged to the side, it goes away")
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


def pixel(x, y):
    """The color on the screen at x, y: a raw screencap (a header of 12 or 16 bytes, then RGBA rows)."""
    raw = adb("exec-out", "screencap")
    w, h = struct.unpack("<II", raw[:8])
    head = len(raw) - w * h * 4
    i = head + (y * w + x) * 4
    return raw[i], raw[i + 1], raw[i + 2]


x1, y1, x2, y2 = map(int, re.findall(r"\d+", find("praia.jpg").get("bounds")))
seen = [pixel(x1 + (x2 - x1) * k // 8, (y1 + y2) // 2) for k in (1, 3, 5, 7)]  # off the edges between the bars
need(max(max(p) - min(p) for p in seen) > 80, f"the thumbnail of praia.jpg is gray, not the photo: {seen}")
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


def video_playing(timeout=20):
    """A video moving on the screen (the Gallery plays it): two captures a moment apart differ in the middle. While a
    video plays the screen never settles, and reading its buttons (which hide by themselves) is not reliable."""
    end = time.time() + timeout
    while time.time() < end:
        a, w, h, _ = boot_frame()
        time.sleep(1.5)
        b, w2, h2, _ = boot_frame()
        if w and (w, h) == (w2, h2) and len(a) == len(b) == w * h * 4:
            mid = slice((h // 3) * w * 4, (2 * h // 3) * w * 4)  # the pixels come without the header
            if a[mid] != b[mid] and max(a[mid]) > 40: return True
        time.sleep(0.5)
    return False


def stopped_at():
    """Milliseconds the Gallery kept for onda.mp4 (0 if none)."""
    kept = adb("shell", f"cat {DATA}/rootfs/data/System/ana/app-gallery/posicoes").decode(errors="replace")
    for l in kept.splitlines():
        ms, _, path = l.partition("\t")
        if path.endswith("/onda.mp4") and ms.isdigit(): return int(ms)
    return 0


need(video_playing(), "the video did not play in the Gallery")
shot("galeria-video")
time.sleep(8)
key("KEYCODE_BACK")
find("Informações")  # the player goes back to the video in the Gallery
time.sleep(2)
first = stopped_at()
need(first > 5000, f"the Gallery did not keep where the video stopped: {first} ms")
tap("Reproduzir")
need(video_playing(), "the video did not play again in the Gallery")
time.sleep(3)
_, w, h, _ = boot_frame()
adb("shell", "input", "tap", str(w // 2), str(h // 4))  # its buttons, for the picture
time.sleep(1)
shot("galeria-video-controles")
key("KEYCODE_BACK")
find("Informações")
time.sleep(2)
again = stopped_at()
need(again >= first + 2000, f"the video did not continue where it stopped: {first} ms, then {again} ms")
key("KEYCODE_BACK")
home()
step("gallery: import, album, information, rename, save, move; a video larger than 32 MB plays in the Gallery and continues where it stopped")

photo = f"{DATA}/rootfs/home/ana/Midia/Ferias/praia_azul.jpg"
def in_trash():
    return b"praia_azul.jpg" in adb("shell", f"ls {DATA}/rootfs/home/ana/.Lixeira/files")
app("Galeria")
tap("Tudo")
tap("praia_azul.jpg")
tap("Apagar")
find("Mover “praia_azul.jpg” para a lixeira?")
shot("trash-ask")
tap("Mover para a lixeira")
time.sleep(2)
need(in_trash() and b"yes" not in adb("shell", f"[ -e {photo} ] && echo yes"), "the photo did not go to the trash")
tap("Lixeira")
tap("praia_azul.jpg")
shot("trash")
tap("Restaurar")
time.sleep(2)
need(b"yes" in adb("shell", f"[ -e {photo} ] && echo yes") and not in_trash(), "the photo did not come back from the trash")
find("A lixeira está vazia")
key("KEYCODE_BACK")
tap("praia_azul.jpg")
tap("Apagar")
tap("Mover para a lixeira")
time.sleep(2)
app("Arquivos")
scroll("Lixeira")
tap("Lixeira")
tap("praia_azul.jpg")
tap("Apagar para sempre")
tap("Apagar")
find("A lixeira está vazia")
need(not in_trash(), "the photo was not deleted forever")
home()
tap("Visão geral")  # the windows opened later keep their order
tap("Fechar Arquivos")
home()
step("trash: delete, restore and delete forever")

app("Arquivos")
tap("Mídia")
tap("onda.mp4")
need(video_playing(30), "a video opened in Files did not play in the Gallery")
shot("arquivos-video-na-galeria")
key("KEYCODE_BACK")
find("Informações")
key("KEYCODE_BACK")
find("onda.mp4")  # opened by Files: goes back to it
adb("shell", "input", "keycombination", "KEYCODE_ALT_LEFT", "KEYCODE_F4")  # Files and the Gallery close, like before this step
time.sleep(1.5)
need(not on_screen("onda.mp4"), "Alt+F4 did not close Files")
app("Galeria")
find("Tudo")
adb("shell", "input", "keycombination", "KEYCODE_ALT_LEFT", "KEYCODE_F4")  # closes the Gallery: the overview later counts on it
time.sleep(1.5)
need(not on_screen("Tudo"), "Alt+F4 did not close the Gallery")
home()
step("Files: a video opens and plays in the Gallery")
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
# stopping: a ring with a small red square in the middle, not a red square the size of the button
stop = next((n for n in nodes() if n.get("content-desc") == "Parar gravação"), None)
need(stop is not None, "no Parar gravação while recording")
x1, y1, x2, y2 = map(int, re.findall(r"\d+", stop.get("bounds")))
px, w, h, _ = boot_frame()
red = sum(1 for yy in range(y1, y2) for xx in range(x1, x2)
          if px[(yy * w + xx) * 4] > 180 and px[(yy * w + xx) * 4 + 1] < 80 and px[(yy * w + xx) * 4 + 2] < 80)
need(red < 0.4 * (x2 - x1) * (y2 - y1), f"the red of Parar gravação is too big: {red} of {(x2 - x1) * (y2 - y1)} pixels")
need(red > 0.03 * (x2 - x1) * (y2 - y1), f"Parar gravação has no red square: {red} pixels")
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
rotate(True)
shot("camera-landscape")
time.sleep(1)
x, y = center("Gravar vídeo")
adb("shell", "input", "tap", str(x), str(y))
time.sleep(4)
rotate(False)
shot("camera-rotated-recording")
tap("Parar gravação")
time.sleep(3)
need(len(saved()) == 4, f"video recorded while rotating was not saved: {saved()}")
privacy_switch("Câmera")
app("Câmera")
find("A câmera está desligada na privacidade do Shield OS.")
shot("camera-privacy")
need(not camera_open(), "the switch did not turn the camera off")
privacy_switch("Câmera")
app("Câmera")
find("Gravar vídeo")
tap("Barra superior")
tap("Bloquear")
time.sleep(2)
need(not camera_open(), "the camera stayed on with the screen locked")
unlock("segredo1")
tap("Última foto")  # the last one is a video: it plays in the Gallery
find_any(["Velocidade", "Vídeo"], 30)
key("KEYCODE_BACK")
find("Informações")
key("KEYCODE_BACK")
find("Gravar vídeo")  # opened by Camera: goes back to it
tap("Trocar de câmera")  # back to the back camera: the night mode is only there
time.sleep(3)
tap("Foto")
time.sleep(3)
tap("Flash desligado")  # a tap lights the lamp at once, without the menu
time.sleep(1)
need(not on_screen("Flash automático"), "a tap on the flash opened the menu")
if on_screen("Lanterna"):
    hold("Lanterna")
    find("Flash automático")
    key("KEYCODE_BACK")
    tap("Lanterna")
    find("Flash desligado")
step("camera: a tap on the flash turns the light on and off; holding shows the options")
tap("Noite")
find("Tirar foto noturna")
need(not on_screen("Flash desligado") and not on_screen("Lanterna"), "the flash stays in the night mode")
shot("camera-night")
tap("Tirar foto noturna")
for _ in range(40):
    if any(f.startswith("NIGHT_") for f in saved()): break
    time.sleep(1)
need(any(f.startswith("NIGHT_") for f in saved()), f"night photo was not saved: {saved()}")
adb("pull", f"{PHOTOS}/" + next(f for f in saved() if f.startswith("NIGHT_")), "/tmp/noite.jpg", check=True)
need(open("/tmp/noite.jpg", "rb").read(3) == b"\xff\xd8\xff", "the night photo is not a JPEG")
tap("Foto")
home()
step("camera: photo, front and back, video with sound, permission, privacy, lock and night mode")

# ---------- about ----------
app("Configurações")
scroll("Sobre")
tap("Sobre")
find("Núcleo")  # the kernel in use: of the package shield-kernel, or the copy of the APK and why
need(on_screen("Do pacote shield-kernel") or on_screen("Cópia de reserva do app"), "the kernel in use is not shown")
shot("about-kernel")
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

app("Configurações")
scroll("Aplicativos")
tap("Aplicativos")
find("Mostrar aplicativos do sistema")
need(not on_screen("Câmera"), "system apps are shown without asking")
tap("Mostrar aplicativos do sistema")
tap("Câmera")
find("Aplicativo do sistema")
find("Desinstalar")
shot("settings-app")
home()
step("settings: apps, with and without the ones of the system")

# ---------- bar ----------
find("Barra: Configurações")
need(not on_screen("Barra: Programas"), "Programas is in the bar of a new installation")
tap(MENU)
hold("Calculadora")
tap("Adicionar à barra")
key("KEYCODE_BACK")
find("Barra: Calculadora")
(ax, ay), (bx, _) = center("Barra: Arquivos"), center("Barra: Configurações")
adb("shell", "input", "draganddrop", *map(str, (ax, ay, bx, ay, 1500)))
time.sleep(1)
if center("Barra: Arquivos")[0] <= center("Barra: Configurações")[0]:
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
spot = center("Barra: Configurações")
tap(MENU)
drag(center("Monitor"), (300, 1250))
find(MENU)
find("Monitor")
tap(MENU)
drag(center("Cofre"), (700, 1250))
need(on_screen("Monitor") and on_screen("Cofre") and on_screen(MENU), "drag to the home screen")
top = int(re.findall(r"\d+", find("Tela inicial").get("bounds"))[1])  # the targets appear at the top of the home screen
tap(MENU)
drag(center("Música"), (540, top + 60))
find(MENU)
need(not on_screen("Música"), "Cancel did not stop the drag")
shot("screen-with-icons")
need(center("Monitor")[0] < center("Cofre")[0], "order of the icons")
drag(center("Cofre"), center("Monitor"))
need(center("Monitor")[0] > center("Cofre")[0], "reorder the home screen")
tap(MENU)
drag(center("Editor de Texto"), spot)
find("Barra: Editor de Texto")
drag(center("Barra: Editor de Texto"), (300, 1600))
need(on_screen("Editor de Texto") and not on_screen("Barra: Editor de Texto"), "move from the bar to the screen")
drag(center("Monitor"), (540 + 210, top + 60))  # Cancel, on the right
need(on_screen("Monitor"), "Cancel removed the icon")
drag(center("Editor de Texto"), (540 - 210, top + 60))  # Remove, on the left
need(not on_screen("Editor de Texto") and on_screen("Monitor"), "drop on Remove")
tap("Monitor")
find("Recursos")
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
find("Selecionar tudo")  # at the top, with Cancelar
find("Marcado: trabalho")  # the round mark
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
for f in ["shield-tools.spi", "shield-compiler.spi", "java.spi", "tor-x64.spi", "packages.idx"]:
    put(f"{os.path.dirname(rootfs)}/packages/{f}", f"{DATA}/packages/{f}")
app("Terminal")
term("clear")
term("hello-shield > ola.txt")
need(exists("/home/ana/ola.txt"), "command-line tools stopped working in the Terminal")
term("spi update", 6)  # the daily search at login already saved the published list; this one is local
term("spi search tools", 4)
shot("spi-search")
term("spi install shield-tools", 12)  # no password: it does not touch the system
need(exists("/usr/bin/shield-tools") and exists("/usr/bin/shield-compiler") and exists("/usr/lib/apps/java.lib"), "tools were not downloaded")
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
find("Tema escuro: ligado")
need(not keyboard(), "the keyboard covers the panel")
shot("panel-with-keyboard")
key("KEYCODE_BACK")
time.sleep(1)
need(keyboard(), "the keyboard did not come back")
step("Terminal: selection, copy, cut, paste, Tab, and the panel over the keyboard")


# ---------- hdownload ----------
def content(path):
    return adb("exec-out", "cat", f"{DATA}/rootfs{path}")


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
term("shield-tools new contador counter")
code = f"{DATA}/rootfs/home/ana/contador/Main.java"
need(exists("/home/ana/contador/Main.java"), "project was not created")
good = adb("exec-out", "cat", code)
open("/tmp/bad.java", "wb").write(good.replace(b"total += n", b"totl += n"))
put("/tmp/bad.java", code)
term("clear")
term("shield-compiler contador", 20)
shot("compiler-error")
need(not exists("/home/ana/contador/build/run", 3), "code with a mistake was compiled")
open("/tmp/good.java", "wb").write(good)
put("/tmp/good.java", code)
term("clear")
term("shield-tools run contador", 20)
find("Total: 0")
tap("+1")
find("Total: 1")
shot("created-app")
key("KEYCODE_BACK")
find("Terminal")
term("shield-tools install contador", 20)
need(exists("/usr/lib/apps/contador.run"), "app was not installed")
shot("installed-app")
term("clear")
term("shield-tools new tarefas todo")
term("shield-tools run tarefas", 20)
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
step("Shield Tools: download, create, compiler error, run, install and open from the menu")

# ---------- installer ----------
software()
scroll("hello-shield")
tap("hello-shield")
tap("Desinstalar")
find("Remover hello-shield?")
tap("Remover")
confirm_password()
time.sleep(3)
scroll("Disponíveis para instalar")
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

software()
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
scroll("Atualizações")
need(not on_screen("Programas"), "Programas is still in Settings")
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
tap("Ver arquivos")
find("Pasta vazia")  # Files, in the Vault folder (the lock in the status bar is also "Cofre aberto")
need(not on_screen("Ver arquivos"), "'See files' did not open Files")
key("KEYCODE_BACK")
find("Ver arquivos", 10)  # Back returns to the vault, not to the start of Files
need(not on_screen("Suas pastas"), "Back went to the start of Files")
app("Monitor")
find("Recursos")
shot("monitor")
home()
tap(MENU)
x1, y1, x2, y2 = map(int, re.findall(r"\d+", find("Calculadora").get("bounds")))
adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
grab = subprocess.Popen(["adb", "exec-out", "screencap", "-p"], stdout=open(f"{shots}/abrindo-calculadora.png", "wb"))
seen = on_screen("Abrindo Calculadora")  # the icon before the app: 300 ms at least, a dump may come later
grab.wait()
print("splash of the Calculator " + ("seen" if seen else "not caught (too fast for uiautomator)"))
find("=")
for k in ["7", "×", "6", "="]:
    tap(k)
find("42")
step("vault, monitor and calculator")

home()
rotate(True)
shot("landscape-home")
need(not lying(), "the home screen lay down")
tap(BAR)
find("Modo retrato: desligado")  # the system stands up, but the button stays off
tap(BAR)
tap(MENU)
need(not lying(), "the app menu lay down")
tap("Arquivos")
find("Download")
need(not lying(), "Files lay down")
app("Galeria")
time.sleep(2)
need(lying(), "the Gallery did not follow the phone")
shot("landscape-gallery")
need(not any(re.fullmatch(r"\d{1,2}:\d\d( [AP]M)?", n.get("text") or "") for n in nodes()), "the bar still shows the clock lying down")
home()
time.sleep(2)
need(not lying(), "the home screen stayed lying down")
rotate(False)
tilt(True)
app("Galeria")
time.sleep(2)
need(not lying(), "with portrait mode on the Gallery lay down")
tilt(False)
home()
step("portrait: the system stands up, only Camera and Gallery follow the phone")

key("KEYCODE_POWER")
time.sleep(1)
key("KEYCODE_WAKEUP")
adb("shell", "wm", "dismiss-keyguard")
unlock("segredo1")
step("locks when the screen turns off")
software()
tap("Calculadora")
tap("Desinstalar")
find("Remover Calculadora?")
tap("Remover")
confirm_password()
time.sleep(3)
tap("Barra superior")
tap("Desligar")
tap("Reiniciar")
boot_animation("reboot-animation")
find("Deslize para cima para desbloquear", 90)
adb("shell", "am", "force-stop", PKG)
launch("--ez", "ui_test", "true")
unlock("segredo1")
find("Barra: Configurações")
if on_screen("Barra: Terminal"):
    raise SystemExit("FAILED: the bar was not remembered")
need(on_screen("Monitor") and on_screen("Cofre"), "the home screen was not remembered")
need(exists("/data/System/ana/shield-ui/home"), "the home screen is not in /data")
# the first start after the update ran the spi of the kernel that was installed; this one removes the Video app
need(b"yes" not in adb("shell", f"[ -e {DATA}/rootfs/var/lib/spi/installed/app-video.manifest ] && echo yes"),
     "the Video app is still installed after restarting: it left the system")
need(b"yes" not in adb("shell", f"[ -e {DATA}/rootfs/usr/share/applications/video.app ] && echo yes"), "video.app is still there")
app("Cofre")
find("Cofre trancado")
step("data and bar kept, vault locked after restarting")

software()
scroll("Disponíveis para instalar")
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
time.sleep(1)
need(not on_screen("Abrindo Calculadora"), "the screen of the icon stayed after the app was refused")
step("tampered code is refused")

# ---------- parts of the system ----------
app("Configurações")
scroll("Aplicativos")
tap("Aplicativos")
find("Mostrar aplicativos do sistema")
time.sleep(1.5)
if not on_screen("Câmera"):  # may be on since the first visit
    tap("Mostrar aplicativos do sistema")
scroll("shieldUI")
tap("shieldUI")
find("Necessário para o sistema: não pode ser removido.")
need(not on_screen("Desinstalar"), "a part of the system can be uninstalled")
shot("settings-system-part")
key("KEYCODE_BACK")
for part in ("Centro de atualização", "Notificações", "Rede"):
    for _ in range(10): swipe(540, 900, 540, 1700)  # back to the top of the list (longer with the packages of the system)
    scroll(part)
    tap(part)
    find("Necessário para o sistema: não pode ser removido.")
    need(not on_screen("Desinstalar"), f"{part} can be uninstalled")
    key("KEYCODE_BACK")
scroll("Toque e gestos")
tap("Toque e gestos")
tap("Abrir")
find("Sensibilidade")
shot("touch-settings")
tap("Toque duplo para bloquear")
tap("Toque duplo para bloquear")
home()
step("settings: parts of the system cannot be removed, gestures have settings")

adb("shell", f"mv {DATA}/rootfs/usr/lib/apps/shield-ui.dex {DATA}/rootfs/usr/lib/apps/shield-ui.old", check=True)
adb("shell", "am", "force-stop", PKG)
launch("--ez", "ui_test", "true")
unlock("segredo1")
find("Modo de segurança", 40)
shot("safe-mode")
tap("Reinstalar")
confirm_password()
find(MENU, 60)
shot("repaired")
step("safe mode when shieldUI does not open, and repair")

app("Calendário")
find("Mês: ligado")
shot("calendar")
tap("Feriados")  # the emulator is in the United States: Brazil is chosen by hand
find("Não mostrar feriados")
tap("Buscar país")
write("País", "Brasil")
tap("Buscar")
tap("Brasil")
find("Mês: ligado")
tap("Ir para data")
write("dd/mm/aaaa", "25/12/2026")
tap("Ir")
find("Natal")
shot("calendar-christmas")
epoch = int(adb("shell", "date", "+%s").decode().strip())
day, start = adb("shell", "date", "-d", f"@{epoch + 120}", "+%d/%m/%Y_%H:%M").decode().strip().split("_")
end = adb("shell", "date", "-d", f"@{epoch + 120 + 3600}", "+%H:%M").decode().strip()
def box(label):
    """Taps the text field itself, not its label above it."""
    for _ in range(20):
        n = next((n for n in nodes() if n.get("content-desc") == label and n.get("class") == "android.widget.EditText"), None)
        if n is not None: break
        time.sleep(1)
    need(n is not None, f"no field '{label}'")
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(0.6)


tap("Novo evento")
box("Título")
adb("shell", "input", "text", "Dentista")
for f, v in (("Data (dd/mm/aaaa)", day), ("Início (hh:mm)", start), ("Fim (hh:mm)", end)):
    box(f)
    key("KEYCODE_MOVE_END")
    for _ in range(12): key("KEYCODE_DEL")
    adb("shell", "input", "text", v)
if keyboard(): key("KEYCODE_BACK")  # the number pad does not close with Esc
scroll("Lembrete")
tap("Lembrete")
tap("Na hora")
scroll("Salvar")
tap("Salvar")
find("Dentista")
tap("Semana")
find("Dentista")
shot("calendar-week")
tap("Dia")
find("Dentista")
shot("calendar-day")
need(exists("/data/System/ana/shield-calendar/eventos.tsv"), "the events are not in /data")
home()
banner = False
for _ in range(150):
    ns = nodes()
    if any(match(n, "Dentista") for n in ns) and not banner:  # the banner over the home screen
        banner = True
        shot("notification-banner")
    if any((n.get("content-desc") or "").startswith("Notificações: ") for n in ns): break
    time.sleep(1)
need(bell(), "the reminder did not ring")
print("       banner seen:", banner)
tap(BAR)
tap_node(starting("Notificação: Dentista"))
find("Editar evento")
box("Título")
key("KEYCODE_MOVE_END")
adb("shell", "input", "text", "%scedo")
if keyboard(): key("KEYCODE_BACK")
scroll("Salvar")
tap("Salvar")
tap("Dentista cedo")
scroll("Apagar evento")
tap("Apagar evento")
tap("Apagar")
# the day may have a holiday (the emulator's date is the real one): what matters is that the event left
for _ in range(20):
    if not on_screen("Dentista cedo"):
        break
    time.sleep(0.5)
need(not on_screen("Dentista cedo"), "the deleted event is still on the day")
home()
step("calendar: month, holidays, event with reminder in the notifications, week, day, edit and delete")

# ---------- notifications, network, region and updates ----------
app("Configurações")
tap("Notificações")
find("Não perturbe")
shot("notification-settings")
tap("Galeria")  # blocked: the screenshot no longer notifies
home()
tap(BAR)
tap("Captura de tela")
time.sleep(4)
need(not on_screen("Captura salva na Galeria"), "a blocked app notified")
adb("shell", f"rm -r {DATA}/rootfs/home/ana/Midia/Capturas")
app("Configurações")
tap("Notificações")
tap("Galeria")
home()
step("notifications: settings block an app")

app("Configurações")
tap("Rede")
find("Conexão do celular")
find("Acesso por aplicativo")
shot("network")
tap("Uso de dados")
starting("Total: ")
need(on_screen("Sistema e Terminal") or on_screen("Atualizações"), "the data usage is empty after downloads")
shot("network-usage")
key("KEYCODE_BACK")
tap("Firewall")
find("Regras gerais")
home()
step("network: connection, access, data usage and firewall")

app("Configurações")
tap("Idioma e região")
tap("Formato da hora")
tap("24 horas")
time.sleep(1)
need(re.fullmatch(r"\d{2}:\d{2}", clock()), f"the clock is not in 24 hours: '{clock()}'")
tap("Fuso horário")
tap("Buscar cidade")
write("Cidade", "Tokyo")
tap("Buscar")
tap("Tokyo")
time.sleep(1)
utc = int(adb("shell", "date", "-u", "+%H").decode().strip())
need(clock().startswith(f"{(utc + 9) % 24:02d}:"), f"the clock did not follow the time zone: '{clock()}' (UTC {utc})")
shot("region")
tap("Fuso horário")
tap("Automático (do celular)")
tap("Formato da hora")
tap("Automático")
home()
step("region: 24 hours and time zone change the clock")

app("Centro de atualização")
find("Últimas atualizações")
starting("Instalado: versão")
shot("update-center")
tap("Procurar atualizações")
for _ in range(90):
    if on_screen("Tudo atualizado") or on_screen("Disponíveis") or on_screen("Não foi possível procurar"): break
    time.sleep(1)
need(on_screen("Tudo atualizado") or on_screen("Disponíveis") or on_screen("Não foi possível procurar"), "the search did not finish")
need(not on_screen("Instalar"), "this build is the newest and Shield App was offered again")
shot("update-center-checked")
home()
step("update center: history and search for updates")

# ---------- su, keyboard, USB, holidays and the camera hole ----------
app("Terminal")
term("clear")
term('su -c "whoami > /home/ana/su.txt"', 3)
if not exists("/home/ana/su.txt", 3):  # asks the password of ana unless sudo was used a moment ago
    term("segredo1", 3)
need(exists("/home/ana/su.txt") and content("/home/ana/su.txt").strip() == b"root", "su did not make ana root")
term("clear")
term("lsusb > /home/ana/usb.txt")
need(exists("/home/ana/usb.txt") and b"Nenhum dispositivo USB conectado" in content("/home/ana/usb.txt"), "lsusb without devices")
home()
step("su: an administrator becomes root with their own password; lsusb")


def combo(*keys):
    adb("shell", "input", "keycombination", *keys)
    time.sleep(1.5)


combo("KEYCODE_CTRL_LEFT", "KEYCODE_ALT_LEFT", "KEYCODE_T")
find("Opções do terminal")
home()
app("Monitor")
find("Recursos")
combo("KEYCODE_ALT_LEFT", "KEYCODE_ESCAPE")
find("Opções do terminal")
shot("alt-esc")
combo("KEYCODE_ALT_LEFT", "KEYCODE_F4")
need(not on_screen("Opções do terminal"), "Alt+F4 did not close the Terminal")
home()
step("keyboard: Ctrl+Alt+T, Alt+Esc and Alt+F4")

app("Configurações")
tap("Dispositivos USB")
find("Nenhum dispositivo conectado")
find("Atalhos de teclado e mouse")
shot("usb-devices")
home()
adb("shell", "am", "broadcast", "-a", "com.shield.app.TEST_USB", "--es", "kind", "keyboard", "--es", "name", "Teclado-Teste", "-p", PKG, check=True)
find("Teclado conectado", 10)
time.sleep(6)
adb("shell", "am", "broadcast", "-a", "com.shield.app.TEST_USB", "--es", "kind", "drive", "--es", "name", "SANDISK", "-p", PKG, check=True)
find("Pen drive conectado", 10)
shot("usb-notice")
time.sleep(6)
tap(BAR)
find("Shield Teclado-Teste  ·  agora")
tap("Limpar tudo")
home()
step("USB: settings and notices when a device is connected")

find("USB: 1 dispositivo", 10)
shot("usb-status")
adb("shell", "am", "broadcast", "-a", "com.shield.app.TEST_USB", "--es", "kind", "keyboard", "--es", "name", "Teclado-Teste", "--ez", "gone", "true", "-p", PKG, check=True)
find("Teclado removido", 10)
time.sleep(6)
adb("shell", "am", "broadcast", "-a", "com.shield.app.TEST_USB", "--es", "kind", "drive", "--es", "name", "SANDISK", "--ez", "gone", "true", "-p", PKG, check=True)
find("Pen drive removido", 10)
time.sleep(6)
need(not on_screen("USB: 1 dispositivo"), "the USB icon stayed in the status bar with nothing connected")
step("USB: icon in the status bar and notices when a device is removed")

app("Configurações")
h0 = (lambda b: b[3] - b[1])(list(map(int, re.findall(r"\d+", find("Aparência").get("bounds")))))
tap("Aparência")
scroll("Enorme")
tap("Enorme")
time.sleep(2)
home()
app("Configurações")
h1 = (lambda b: b[3] - b[1])(list(map(int, re.findall(r"\d+", find("Aparência").get("bounds")))))
shot("text-huge")
need(h1 >= h0 * 1.3, f"the text did not grow ({h0} -> {h1})")
tap("Aparência")
scroll("Padrão")
tap("Padrão")
time.sleep(2)
home()
step("text size: Huge makes the text larger, Standard brings it back")

adb("shell", "am", "broadcast", "-a", "com.shield.app.TEST_UPDATE", "-p", PKG, check=True)
find("Atualização disponível", 15)
find("•  Novidade de teste: modo escuro mais bonito")
shot("update-news")
tap("Mais tarde")
need(not on_screen("Atualização disponível"), "'Later' did not close the news")
step("update available: the news show up with the improvements")

app("Discos")
find("Nenhum disco")
tap("Novo disco")
tap("Continuar")
tap("64 MiB")
confirm_password()
tap("Nova partição")
scroll("Criar")
tap("Criar")
confirm_password()
confirm_password()  # creating and formatting may each ask
tap_node(starting("Partição vda1", 30))
tap("Montar")
tap("Montar")
confirm_password()
confirm_password()  # the new ext4 partition is given to the person who mounted it
for _ in range(30):
    if "montada em" in (starting("Partição vda1", 5).get("content-desc") or ""): break
    time.sleep(1)
need("montada em" in (starting("Partição vda1", 1).get("content-desc") or ""), "the partition was not mounted")
shot("disks")
app("Arquivos")
for _ in range(4):
    if any((n.get("text") or "").startswith("Partição vda1") for n in nodes()): break
    swipe(540, 1700, 540, 900)
starting("Partição vda1", 5)
shot("files-partition")
home()
step("Disks: new virtual disk, partition, format and mount; Files shows it")

# a pen drive: the debug build plays one with a file (there is no USB on the emulator)
adb("shell", "am", "broadcast", "-a", "com.shield.app.TEST_DRIVE", "-p", PKG, check=True)
time.sleep(1)
app("Discos")
tap_node(starting("Shield Test Drive", 30))
find("Com o Android")
tap("Gerenciar partições")
tap("Gerenciar")
confirm_password()
find("Sem tabela de partições", 30)
tap("Criar tabela GPT")
confirm_password()
tap("Nova partição")
find("FAT32 (lido por todos os sistemas)")
need(not on_screen("ext4 (Linux, com permissões)"), "ext4 offered for a pen drive")
scroll("Criar")
tap("Criar")
confirm_password()
confirm_password()  # creating and formatting may each ask
for _ in range(30):
    if "FAT" in (starting("Partição sda1", 5).get("content-desc") or ""): break
    time.sleep(1)
need("FAT" in (starting("Partição sda1", 1).get("content-desc") or ""), "the pen drive partition was not formatted")
shot("disks-usb")
# Shield OS's own FAT32 driver: mount, open in Files, write, unmount and mount again
tap_node(starting("Partição sda1", 5))
tap("Montar")
tap("Montar")  # the folder suggested in the dialog
confirm_password()
for _ in range(30):
    if "montada em" in (starting("Partição sda1", 5).get("content-desc") or ""): break
    time.sleep(1)
desc = starting("Partição sda1", 1).get("content-desc") or ""
need("montada em" in desc, "the pen drive partition was not mounted")
mp = re.search(r"montada em (/\S+)", desc).group(1)
tap_node(starting("Partição sda1", 5))
tap("Abrir em Arquivos")
find("Pasta vazia")
app("Terminal")
term(f"echo pen-drive > {mp}/nota.txt; mkdir {mp}/Fotos", 3)
app("Arquivos")
for _ in range(5):
    if on_screen("Pasta pessoal"): break
    key("KEYCODE_BACK")
    time.sleep(1)
for _ in range(4):
    if any((n.get("text") or "").startswith("Pen drive sda1") for n in nodes()): break
    swipe(540, 1700, 540, 900)
tap_node(starting("Pen drive sda1", 10))
find("nota.txt")
find("Fotos")
shot("usb-files")
app("Discos")
tap_node(starting("Shield Test Drive", 30))
tap_node(starting("Partição sda1", 10))
tap("Desmontar")
confirm_password()
for _ in range(30):
    if "montada em" not in (starting("Partição sda1", 5).get("content-desc") or ""): break
    time.sleep(1)
tap_node(starting("Partição sda1", 5))
tap("Montar")
tap("Montar")
confirm_password()
for _ in range(30):
    if "montada em" in (starting("Partição sda1", 5).get("content-desc") or ""): break
    time.sleep(1)
tap_node(starting("Partição sda1", 5))
tap("Abrir em Arquivos")
find("nota.txt")
step("pen drive: mounted with Shield OS's own FAT32 driver, files written, kept after mounting again")
app("Discos")
tap_node(starting("Shield Test Drive", 30))
scroll("Ejetar")
tap("Ejetar")
tap("Ejetar")  # mounted: "Unmount and eject?"
confirm_password()
find("Shield Test Drive ejetado", 20)
tap("Fechar")
home()
adb("shell", "am", "broadcast", "-a", "com.shield.app.TEST_DRIVE", "--ez", "gone", "true", "-p", PKG, check=True)
step("Disks: a pen drive gets a GPT table and a FAT32 partition written by Shield OS, then is ejected")

# Shield GL: the 3D Demos app draws with the processor in a canvas; buttons change the scene, dragging turns it
def text_with(part, timeout=30):
    end = time.time() + timeout
    while time.time() < end:
        for n in nodes():
            if part in (n.get("text") or ""): return n
        time.sleep(0.5)
    need(False, f"no text with '{part}'")


app("Demos 3D")
time.sleep(6)
# while it spins the screen never rests and uiautomator cannot read it: a tap on the picture pauses it
adb("shell", "input", "tap", "540", "700")
time.sleep(2)
pic = find("Imagem do programa", 40)
text_with("triângulos")
text_with("FPS")
shot("gl-gears")
tap("Cubo")
text_with(" 12 triângulos")
x1, y1, x2, y2 = map(int, re.findall(r"\d+", pic.get("bounds")))
swipe((x1 + x2) // 2 - 200, (y1 + y2) // 2, (x1 + x2) // 2 + 200, (y1 + y2) // 2 + 60)
time.sleep(1)
find("Imagem do programa")
shot("gl-cube")
home()
step("3D Demos (Shield GL): picture, scene buttons and dragging")

# Véu, the browser: white home page with shortcuts, the bars, a shortcut of your own, the menu, a real page,
# the history, and the tab manager with normal and anonymous tabs
def page_tap(css_x, css_y):
    """Taps the page drawn by Véu at a point in CSS pixels (the page is as wide in CSS pixels as in dp)."""
    pg = find("Página da web")
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", pg.get("bounds")))
    density = int(re.findall(r"\d+", adb("shell", "wm", "density").decode())[-1]) / 160
    width_css = (x2 - x1) / density
    adb("shell", "input", "tap", str(int(x1 + (width_css / 2 + css_x) * density)), str(int(y1 + css_y * density)))
    time.sleep(1)


def descs(prefix):
    return [n for n in nodes() if (n.get("content-desc") or "").startswith(prefix)]


app("Véu")
find("Página da web", 40)
find("Pesquisar ou digitar endereço")
find("Menu")
find("Abas")
shot("veu-inicio")
page_tap(-100, 275)  # the + below the Instagram shortcut (first column, second row)
find("Novo atalho")  # the question in the center, over the page
find("Nome")
shot("veu-atalho-centro")
write("Link", "wikipedia.org")
tap("Salvar")
find("Página da web")
time.sleep(1)
shot("veu-atalho")
tap("Menu")
for t in ("Favoritos", "Histórico", "Desktop", "Bloqueador de anúncio", "Download", "Conta", "Ajustes", "Localizar na página", "Fechar menu"):
    find(t)  # the grid of the menu and the arrow that closes it
shot("veu-menu")
hold("Bloqueador de anúncio")  # touch and hold opens its options; a tap only turns it on and off
find("Bloquear anúncios e rastreadores")
shot("veu-bloqueador-segurar")
key("KEYCODE_BACK")
tap("Menu")
tap("Ajustes")  # menus in categories, each one opens its screen; no search bar there
for t in ("Geral", "Pesquisa", "Privacidade e segurança", "Bloqueador de anúncios", "Rede Tor", "Downloads"):
    find(t)  # Página inicial and Abas are no longer there
shot("veu-ajustes")
tap("Privacidade e segurança")
for t in ("Sem segurança", "Seguro", "Muito seguro", "Permissões de sites", "Ativar cookies", "DNS seguro", "Modo somente HTTPS"):
    find(t)  # the level at the top, and the options under it
shot("veu-ajustes-privacidade")
scroll("Ativar javascript")
find("Ativar digital ao abrir o navegador")
tap("Ativar javascript")  # the menu in the center: the two ways
find("Sem restrição")
find("Com restrição")
shot("veu-ajustes-javascript")
key("KEYCODE_BACK")
scroll("Permitir captura de tela")
tap("Permitir captura de tela")  # the menu in the center: which tabs
find("Abas anônimas")
find("Ambos")
shot("veu-ajustes-captura")
key("KEYCODE_BACK")
key("KEYCODE_BACK")
tap("Downloads")
find("Pasta de download: Download")
find("Ver arquivos baixados")
shot("veu-ajustes-downloads")
tap("Ver arquivos baixados")  # the app Files with that folder alone
find("Nova pasta")
time.sleep(1)
shot("veu-arquivos-baixados")
need(not on_screen("Adicionar") and not on_screen("Voltar"), "the downloaded files have more than the New folder button")
key("KEYCODE_BACK")
tap("Pasta de download: Download")  # chosen in the app Files
find("Usar esta pasta")
key("KEYCODE_BACK")  # up, to the home folder
find("Documentos")
tap("Nova pasta")
write("Nome da pasta", "vazia")
tap("Criar")
tap("vazia")
find("Nenhuma pasta aqui")
shot("veu-escolher-pasta")
tap("Usar esta pasta")
find("Pasta de download: vazia")
tap("Menu")
tap("Download")  # nothing in it yet: an icon and a line in the center
find("Nenhum download baixado")
shot("veu-download-vazio")
# the history before any page: an icon in the center and a line under it
tap("Menu")
tap("Histórico")
if find_any(["Nenhum histórico encontrado", "Hoje"], 20) == "Nenhum histórico encontrado":
    need(any(n.get("content-desc") == "Nenhum histórico encontrado" for n in nodes()), "the empty history has no icon")
    shot("veu-historico-vazio")
key("KEYCODE_BACK")
put("/tmp/praia.jpg", f"{DATA}/rootfs/home/ana/vazia/praia.jpg")
tap("Menu")
tap("Download")
text_with("praia.jpg")
shot("veu-download")
tap("Menu")
tap("Ajustes")
tap("Downloads")
tap("Pasta de download: vazia")
find("Nenhuma pasta aqui")
key("KEYCODE_BACK")
tap("Download")
tap("Usar esta pasta")
find("Pasta de download: Download")
key("KEYCODE_BACK")
scroll("Torrent")
tap("Torrent")  # always on and always direct, never through Tor: no switch, the warning comes with the first torrent
find("Limite de download: Sem limite")
need(not any("veem o seu IP" in (n.get("text") or "") for n in nodes()), "Ajustes > Torrent still has the line at the top")
find("Enviar enquanto baixa")
need(not on_screen("Ativar torrent"), "Ajustes > Torrent still has Ativar torrent")
shot("veu-ajustes-torrent")
key("KEYCODE_BACK")
for _ in range(3): swipe(540, 900, 540, 1700)
tap("Pesquisa")
for t in ("Mecanismo de pesquisa", "Startpage", "Mojeek", "Brave Search", "Sugestões de pesquisa", "Sugestões de histórico e favoritos"):
    find(t)
shot("veu-ajustes-pesquisa")
key("KEYCODE_BACK")
tap("Bloqueador de anúncios")  # the chart of the week at the top
find("Estatísticas")
text_with("bloqueados")
shot("veu-ajustes-bloqueador")
scroll("Ocultar avisos de cookies")
find("Bloquear anúncios que abrem outra aba")
shot("veu-ajustes-bloqueador-opcoes")
key("KEYCODE_BACK")
tap("Pesquisa")
find("Startpage")
shot("veu-ajustes-pesquisa")
key("KEYCODE_BACK")
# the theme of the whole browser, whatever the one of the system
for name, pic, now in (("Claro", "claro", "Manter tema do sistema"), ("Escuro", "escuro", "Claro")):
    tap_last("Geral")
    tap_node(starting("Tema: "))
    find("Tema do navegador")
    find(f"{now}, selecionado")  # its circle is blue
    need(on_screen("Manter tema do sistema"), "Manter tema do sistema is not in the choice")
    shot(f"veu-tema-{pic}-escolha")
    tap(name)
    find(f"Tema: {name}")
    shot(f"veu-tema-{pic}-geral")
    key("KEYCODE_BACK")
    shot(f"veu-tema-{pic}-ajustes")
    tap("Privacidade e segurança")
    shot(f"veu-tema-{pic}-privacidade")
    key("KEYCODE_BACK")
    key("KEYCODE_BACK")
    find("Página da web")
    shot(f"veu-tema-{pic}-inicio")
    tap("Menu")
    find("Fechar menu")
    shot(f"veu-tema-{pic}-menu")
    tap("Ajustes")
# Tor: off at first, with only the switch; on, the options and a notification that stays
tap("Rede Tor")
find("Ativar tor")
lead = center("Ative a rede tor para navegar em segurança.")
need(abs(lead[0] - 540) < 60, f"the line of Rede Tor is not centered: {lead}")
need(not on_screen("Pontes: desligadas"), "the Tor options only show with Tor on")
shot("veu-ajustes-tor-desligado")
tap("Ativar tor")
# at the top: how far it is while connecting; with Tor already running (the anonymous tabs) it says connected at once
end, seen = time.time() + 20, None
while time.time() < end and not seen:
    for n in nodes():
        t = n.get("text") or ""
        if t.startswith("Conectando à rede tor · ") or t == "Conectado à rede tor":
            seen = t
    time.sleep(0.3)
need(seen, "no banner at the top when Tor turned on")
need(seen == "Conectado à rede tor" or re.search(r" · \d+%$", seen), f"no percentage: {seen}")
shot("veu-tor-aviso-topo")
find("Pontes: desligadas")
shot("veu-ajustes-tor-conectando")
find("Estado: Conectado ao Tor", 180)
shot("veu-ajustes-tor")
tap(BAR)
row = find("Notificação: Conectado à rede tor")
time.sleep(1)
need(not any((n.get("text") or "").startswith("Conectando à rede tor") for n in nodes()), "the banner stays at the top with the panel open")
shot("veu-tor-notificacao")
before = row.get("bounds")
side_swipe(row)
need(find("Notificação: Conectado à rede tor").get("bounds") == before, "the notification of Tor does not come back after dragged")
shot("veu-tor-notificacao-arrastada")
if on_screen("Limpar tudo"):
    tap("Limpar tudo")
    tap(BAR)
    find("Notificação: Conectado à rede tor")  # it stays
# the panel follows the theme: white with the dark theme off (an earlier step may have left either one on)
dark_now = on_screen("Tema escuro: ligado")
for want in ([False, True] if dark_now else [True, False]):
    tap("Tema escuro: desligado" if want else "Tema escuro: ligado")  # the tile closes the panel
    tap(BAR)
    find("Tema escuro: ligado" if want else "Tema escuro: desligado")
    find("Notificação: Conectado à rede tor")
    shot("painel-escuro" if want else "painel-claro")
key("KEYCODE_BACK")
tap("Ativar tor")
end = time.time() + 15
while time.time() < end and on_screen("Pontes: desligadas"): time.sleep(1)
need(not on_screen("Pontes: desligadas"), "with Tor off its options go away")
tap(BAR)
time.sleep(1)
need(not on_screen("Notificação: Conectado à rede tor"), "with Tor off the notification goes away")
key("KEYCODE_BACK")
key("KEYCODE_BACK")
key("KEYCODE_BACK")
find("Pesquisar ou digitar endereço")
step("Véu: theme with round marks, Ativar tor with the percentage at the top, the notification that stays and comes back, the light panel")
write("Pesquisar ou digitar endereço", "example.com")
key("KEYCODE_ENTER")
end = time.time() + 90
# no title bar: the page shows its address in the search bar, and its title in the history below
while time.time() < end and not (on_screen("https://example.com/") or on_screen("Não abriu")):
    time.sleep(2)
time.sleep(2)
shot("veu-pagina")
need(on_screen("https://example.com/") and not on_screen("Não abriu"), "example.com opened in Véu (direct mode, Enter in the search bar)")
tap("Adicionar aos favoritos")  # the star inside the search bar
find("Remover dos favoritos")
find("Recarregar")
tap("Menu")  # on a page Find in page works: its field comes in place of the search bar, and its icon turns green
tap("Localizar na página")
write("Localizar na página", "Example")
text_with("1 de ")
tap("Menu")
find("Fechar menu")
shot("veu-localizar")
tap("Fechar menu")
tap("Fechar busca")
find("Remover dos favoritos")
tap("https://example.com/")  # typing in the search bar: favorites and history on a gray page
text_with("Example Domain")
shot("veu-sugestoes")
for _ in range(3):  # the first Back may only close the keyboard
    if not on_screen("Example Domain"):
        break
    key("KEYCODE_BACK")
    time.sleep(1)
need(not on_screen("Example Domain"), "Back closes the suggestions")
find("https://example.com/")
tap("Menu")  # the same list in the light theme: black on white, with the system in the dark one
tap("Ajustes")
tap_last("Geral")
tap_node(starting("Tema: "))
tap("Claro")
find("Tema: Claro")
key("KEYCODE_BACK")
key("KEYCODE_BACK")
tap("https://example.com/")
text_with("Example Domain")
shot("veu-sugestoes-claro")
for _ in range(3):
    if not on_screen("Example Domain"):
        break
    key("KEYCODE_BACK")
    time.sleep(1)
find("https://example.com/")
tap("Menu")
tap("Histórico")
text_with("Example Domain")
key("KEYCODE_BACK")
find("Página da web")
tap("Início")
end = time.time() + 20
while time.time() < end and on_screen("https://example.com/"):
    time.sleep(1)
need(not on_screen("https://example.com/"), "the Home button goes back to the home page")
step("Véu: home page with shortcuts, + adds one, menu, direct mode, Enter opens example.com and the history shows it")

# pictures by themselves: an inline SVG (red), a WebP chosen by srcset (blue) and the green half of a CSS sprite
here = os.path.dirname(os.path.abspath(__file__))
put(os.path.join(here, "veu", "imagens.html"), "{}/rootfs/home/ana/Download/veu/imagens.html".format(DATA))
put(os.path.join(here, "..", "os", "host", "tests", "webp", "blue.webp"), "{}/rootfs/home/ana/Download/veu/azul.webp".format(DATA))
write("Pesquisar ou digitar endereço", "file:///home/ana/Download/veu/imagens.html")
key("KEYCODE_ENTER")
colors = {}
end = time.time() + 40
while time.time() < end:
    px, w, h, _ = boot_frame()
    colors = {"vermelho": 0, "azul": 0, "verde": 0}
    for i in range(0, w * h * 4, 4 * 7):
        r, g, b = px[i], px[i + 1], px[i + 2]
        if r > 235 and g < 25 and b < 25: colors["vermelho"] += 1
        elif abs(r - 0x15) < 14 and abs(g - 0x65) < 14 and abs(b - 0xC0) < 14: colors["azul"] += 1
        elif g > 235 and r < 25 and b < 25: colors["verde"] += 1
    if min(colors.values()) > 1500:
        break
    time.sleep(1)
shot("veu-imagens-svg-webp-sprite")
need(min(colors.values()) > 1500, "the pictures of the page did not all show by themselves: {}".format(colors))
tap("Início")
find("Pesquisar ou digitar endereço", 20)
step("Véu: pictures load by themselves: inline SVG, WebP chosen in srcset and a CSS sprite")

# a long page: the yellow bar under the search bar while it loads (no "Carregando"), and the bar that hides while scrolling
# big (about 530 KB): it takes a few seconds to be laid out, so the bar stays long enough to be seen
LONG = "https://www.rfc-editor.org/rfc/rfc9293.html"
write("Pesquisar ou digitar endereço", LONG)
key("KEYCODE_ENTER")
seen_bar = False
frames = 0
end = time.time() + 60
while time.time() < end and not seen_bar:
    px, w, h, _ = boot_frame()
    if w and yellow_row(px, w, h):
        seen_bar = True
        count += 1
        open(f"{shots}/{count:02d}-veu-carregando.png", "wb").write(png(px, w, h))
    elif w and frames < 4:  # what was on the screen, if the bar is never seen
        frames += 1
        open(f"{shots}/veu-carregando-quadro-{frames}.png", "wb").write(png(px, w, h))
    time.sleep(0.1)
need(seen_bar, "no yellow bar under the search bar while the page loaded")
end = time.time() + 90
while time.time() < end and not on_screen(LONG):
    time.sleep(2)
need(on_screen(LONG), "the long page did not open")
need(not any((n.get("text") or "").startswith("Carregando") for n in nodes()), "the text Carregando is still there")
swipe(540, 1700, 540, 700)
time.sleep(1.5)
need(not shown(LONG), "scrolling down did not hide the search bar")
shot("veu-barra-escondida")
swipe(540, 800, 540, 1500)
time.sleep(1.5)
if not shown(LONG):
    shot("veu-barra-nao-voltou")  # what the page shows, to tell a bar that stayed folded from a page that did not move
need(shown(LONG), "scrolling up did not bring the search bar back")
shot("veu-barra-de-volta")
# at the top of the page, pulling down shows the round reload icon; letting go reloads (the yellow bar)
for _ in range(6):
    swipe(540, 700, 540, 1700)
time.sleep(1)
pull = subprocess.Popen(["adb", "shell", "input", "swipe", "540", "700", "540", "1500", "2500"])
time.sleep(1.8)
px, w, h, _ = boot_frame()
if w:
    count += 1
    open(f"{shots}/{count:02d}-veu-puxar-para-recarregar.png", "wb").write(png(px, w, h))
pull.wait()
# the reload shows the yellow bar; a page that comes back fast can show it between two reads of the screen, so the
# ring counts too: it goes away as soon as the reload begins (with nothing coming back it keeps turning for 8 s)
let_go = time.time()
seen_bar = ring_left = False
end = let_go + 20
while time.time() < end and not seen_bar and not ring_left:
    px, w, h, _ = boot_frame()
    seen_bar = bool(w) and yellow_row(px, w, h)
    if not seen_bar and time.time() - let_go < 6:
        ring_left = not on_screen("Solte para recarregar")
    time.sleep(0.1)
print("pull:", "yellow bar" if seen_bar else "ring left" if ring_left else "nothing", flush=True)
need(seen_bar or ring_left, "pulling the page down at the top did not reload it (no yellow bar, the ring kept turning)")
shot("veu-recarregou")
end = time.time() + 90
while time.time() < end and not on_screen(LONG):
    time.sleep(2)
step("Véu: pulling down at the top of a site reloads it")
tap("Menu")
tap("Início")
time.sleep(2)
step("Véu: yellow loading bar without the text, the search bar hides while scrolling down and comes back")

def tiles():
    """The tabs in the tab manager (drawn by Véu itself): the X of each one is "Fechar: <title>"."""
    return descs("Fechar: ")


def tap_tile(x):
    title = x.get("content-desc")[len("Fechar: "):]
    tap_node(next(n for n in nodes() if n.get("content-desc") == title))


tap("Abas")
find("Nova aba")
need(len(tiles()) == 1, "the tab manager shows the open tab")
tap("Nova aba")
find("Pesquisar ou digitar endereço", 40)
tap("Abas")
find("Nova aba")
end = time.time() + 10
while time.time() < end and len(tiles()) < 2:
    time.sleep(1)
need(len(tiles()) == 2, "two tabs in the tab manager")
shot("veu-abas")
tap_node(tiles()[-1])  # the newest tab: this one
end = time.time() + 10
while time.time() < end and len(tiles()) != 1:
    time.sleep(1)
need(len(tiles()) == 1 and on_screen("Nova aba"), "the X closes a tab (the current one), and the tab manager goes on in the other")
tap_node(text_with("Anônimo  "))  # the button of the anonymous tabs ("Anônimo  0")
text_with("Nenhuma aba anônima")
tap("Nova aba")
find("Aba anônima: pesquisar ou digitar endereço", 40)
shot("veu-anonima")
tap("Abas")
find("Nova aba")
tap("Mais opções")
tap("Fechar todas as abas")
tap("Fechar todas")
text_with("Nenhuma aba anônima", 20)
tap_node(text_with("Abas  "))  # the button of the normal tabs ("Abas  1")
time.sleep(1)
need(len(tiles()) == 1, "closing all anonymous tabs keeps the normal one")
tap_tile(tiles()[0])
find("Pesquisar ou digitar endereço", 20)
need(not on_screen("Aba anônima: pesquisar ou digitar endereço"), "back in the normal tab")
home()
step("Véu: tab manager with previews, the floating + button, X, anonymous tabs and Close all tabs")


app("Terminal")
term("mkdir -p ~/um-nome-de-pasta-bem-comprido-mesmo; clear; ls ~", 3)
shot("terminal-ls")
term("rmdir ~/um-nome-de-pasta-bem-comprido-mesmo; clear", 1)
home()

home()
tap(BAR)
if on_screen("Limpar tudo"):
    tap("Limpar tudo")
else:
    key("KEYCODE_BACK")  # nothing to clear: the panel is still open
home()
app("Terminal")
time.sleep(3)
term("echo Oi | mail -s Saudacao ana")
for _ in range(60):  # the local mailbox is looked at once a minute
    if bell(): break
    time.sleep(2)
home()
tap(BAR)
starting("Email de ana", 10)
shot("mail-notice")
tap("Limpar tudo")
app("Email")
tap("Saudacao", 30)
find("Oi", 20)
shot("mail")
tap("Responder")
tap("Enviar")
time.sleep(3)
find("De: ana@shield")  # back on the email
key("KEYCODE_BACK")
tap("Atualizar")
find("Re: Saudacao", 30)
home()
for _ in range(45):  # the reply came to this account too: its notice comes within a minute
    if bell(): break
    time.sleep(2)
tap(BAR)
if on_screen("Limpar tudo"):
    tap("Limpar tudo")
else:
    key("KEYCODE_BACK")
home()
step("Email: local mail notice, reading and reply")

# Outlook and Gmail: the login in the page of the provider, with the IDs that come in the package app-mail. An
# administrator may turn one off in /etc/shield/email-oauth.conf (an empty ID): then it says so. With them, Outlook
# opens the page of Microsoft inside Email and Gmail opens Véu, with JavaScript only for that window
OAUTH = f"{DATA}/rootfs/etc/shield/email-oauth.conf"
need(exists("/usr/share/app-mail/oauth.conf"), "the IDs of the logins did not come in the package app-mail")
adb("shell", f"printf 'microsoft.id=\\n' > {OAUTH}")
app("Email")
tap("Ajustes", 30)
tap("Adicionar conta")
tap("Outlook / Hotmail")
find("Login com a Microsoft não configurado", 20)
tap("Fechar")
adb("shell", f"rm -f {OAUTH}")
tap("Adicionar conta")
tap("Outlook / Hotmail")
find("login.microsoftonline.com", 60)  # the note "JavaScript ativado" stays only 3 seconds: the site in the bar says the login opened
need(on_screen("Fechar"), "the login has no X")
need(not on_screen("Avançar") and not on_screen("Início"), "the login still has the bottom bar of Véu")
close_x = [n for n in nodes() if match(n, "Fechar")]
need(close_x and int(re.findall(r"\d+", close_x[0].get("bounds"))[0]) > 540, "the X of the login is not on the right")
need(not any(n.get("class") == "android.webkit.WebView" for n in nodes()), "the page of Microsoft is still inside Email")
time.sleep(8)
shot("email-outlook-veu")
need(not on_screen("JavaScript ativado"), "the note of JavaScript did not go away")
tap("Fechar")
time.sleep(2)
need(not on_screen("Login cancelado"), "closing the login still says it was cancelled")
find("Adicionar conta", 10)
tap("Adicionar conta")
tap("Gmail")
need(not on_screen("Usar senha de app"), "Gmail still opens a menu before the page of Google")
find("accounts.google.com", 60)
need(not on_screen("Pesquisar ou digitar endereço"), "the login of Google has the search bar")
shot("email-gmail-veu")
tap("Fechar")
time.sleep(2)
need(not on_screen("Login cancelado"), "closing the login still says it was cancelled")
adb("shell", f"rm -f {OAUTH}")
home()
step("Email: the IDs come in the system; Outlook and Gmail in Véu, with X, no search bar and no \"Login cancelado\"")

app("Calendário")
tap("Feriados")
tap("Buscar país")
write("País", "Japan")  # adb does not type "ã"; the English name also works
tap("Buscar")
tap("Japão")
tap("Ir para data")
write("dd/mm/aaaa", "29/04/2026")
tap("Ir")
find("Shōwa Day")
shot("calendar-holidays-jp")
tap("Ir para data")
write("dd/mm/aaaa", "21/04/2026")
tap("Ir")
time.sleep(1)
need(not on_screen("Tiradentes"), "the holidays of Brazil stayed with Japan chosen")
tap("Feriados")
tap("Automático")
home()
app("Configurações")
tap("Idioma e região")
find("País")
home()
step("holidays: every country, chosen in the Calendar")


def clock_box():
    for n in nodes():
        if re.fullmatch(r"\d{1,2}:\d{2}( ?[AaPp]\.? ?[Mm]\.?)?", n.get("text") or ""):
            return list(map(int, re.findall(r"\d+", n.get("bounds"))))
    need(False, "no clock in the bar")


adb("shell", "am", "force-stop", PKG)
launch("--ez", "ui_test", "true", "--es", "cutout", "center")
unlock("segredo1")
find(MENU)
x1, _, x2, _ = clock_box()
need(x2 < 540 - 40, f"the clock is under the camera hole: {x1}-{x2}")
shot("bar-cutout")
adb("shell", "am", "force-stop", PKG)
launch("--ez", "ui_test", "true")
unlock("segredo1")
find(MENU)
x1, _, x2, _ = clock_box()
# the emulator gets the camera hole of a Pixel 6 only when its startup command works: asks Android
said = adb("shell", "dumpsys", "display").decode("utf-8", "replace") + adb("logcat", "-d", "-s", "DisplayDeviceRepository").decode("utf-8", "replace")
hole = re.search(r"Bounds=\[Rect\(0, 0 - 0, 0\), Rect\((\d+), 0 - (\d+), \d+\)", said)
if hole and int(hole.group(1)) < 540 < int(hole.group(2)):
    need(x2 < int(hole.group(1)), f"the clock is under the real camera hole of the emulator ({hole.group(1)}-{hole.group(2)}): {x1}-{x2}")
else:
    need(x1 < 540 < x2, f"the clock left the middle without a camera hole: {x1}-{x2}")
step(f"bar: the clock moves away from a camera hole in the middle (emulator {'with' if hole else 'without'} one)")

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
software()
tap("Calculadora")
tap("Desinstalar")
find("Remover Calculadora?")
tap("Remover")
find("Só para administradores")
shot("regular-account-programs")
tap("Fechar")
app("Terminal")
time.sleep(3)
term("shield-tools new oi blank")
term("shield-tools install oi", 20)
need(exists("/usr/lib/apps/oi.run"), "regular account could not install its own app")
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
cx, cy = center("Cancelar")
ox, oy = center("Confirmar")
need(abs(cy - oy) < 10 and cx < ox, f"Cancelar and Confirmar are not side by side, Cancelar on the left: {cx},{cy} {ox},{oy}")
shot("senha-botoes")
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
    need(not on_screen("Adicionar digital"), "the option to add a fingerprint is still there")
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
# after restarting, only the strong fingerprint can log in
adb("logcat", "-c")  # the checks of the kernel and the interface below look only at this start (the first one, before spi installs them, uses the copies of the APK)
adb("shell", "am", "force-stop", PKG)
launch("--ez", "ui_test", "true")
find("Deslize para cima para desbloquear", 60)
swipe(500, 1500, 500, 600)
finger()
find(MENU)
adb("shell", "locksettings", "clear", "--old", "1234")
step("fingerprint unlocks and starts the session")
# after a restart the kernel is the one of the package (spi installed it at the first start), not the copy of the APK
app("Configurações")
scroll("Sobre")
tap("Sobre")
find("Do pacote shield-kernel")
shot("about-kernel-package")
find("Interface do pacote shield-shell")  # the windows and the lock screen came from the package, not the APK
home()
# Settings and Installer come from their packages, not from the copies in the APK
said = adb("logcat", "-d", "-s", "Shield").decode("utf-8", "replace")
need("interface: package shield-shell" in said, "the interface did not come from the package shield-shell")
need("using the copy of the APK" not in said, "an app of a package fell back to the copy of the APK: " +
     "\n".join(l for l in said.splitlines() if "copy of the APK" in l))
step("the kernel comes in the package shield-kernel, checked with the key of the APK")

# ---------- Shield Boot: the boot loader, its menu, safe mode and the backup kernel ----------
def restart(*extra):
    adb("shell", "am", "force-stop", PKG)
    launch("--ez", "ui_test", "true", *extra)


def in_menu(name, word):
    """Searches the menu (all its pages) for word; True when the app name shows up."""
    tap(MENU)
    write("Buscar aplicativos", word)
    time.sleep(1.5)
    there = on_screen(name)
    home()
    return there


def enter():
    """Unlocks with the password: the fingerprint went away with the PIN of the phone (locksettings clear above)."""
    find("Deslize para cima para desbloquear", 90)
    unlock("segredo1")
    find(MENU, 30)


OUTSIDE = f"{DATA}/rootfs/usr/share/applications/teste-fora.app"
adb("shell", f"echo name=Teste de fora > {OUTSIDE} && chown $(stat -c %u:%g {DATA}/rootfs/usr/share/applications) {OUTSIDE}", check=True)
restart("--ei", "boot_loader_ms", "20000")  # the screen stays longer, for the test to read it
find("Shield Boot 1.0", 90)
said = [n.get("text") for n in nodes() if n.get("text")]
need(any(t.startswith("Núcleo: pacote build ") and t.endswith(" · assinatura conferida") for t in said), f"the boot loader does not say the kernel: {said}")
need("Modo: normal" in said and "Toque e segure para abrir o menu de inicialização" in said, f"the boot loader: {said}")
shot("shield-boot")
hold("Shield Boot 1.0")
find("Menu de inicialização")
for t in ("Iniciar normalmente", "Modo de segurança", "Núcleo de reserva (do APK)", "Recuperação"):
    need(on_screen(t), f"'{t}' is not in the boot menu")
shot("shield-boot-menu")
tap("Recuperação")
find("Reparar o sistema")
find("Apagar tudo e reinstalar")
shot("shield-boot-recovery")
tap("Voltar")
tap("Modo de segurança")
boot_animation("boot-animation-safe")
enter()
tap(MENU)
find("Calculadora")
need(not on_screen("contador"), "safe mode shows a program the person installed")
shot("safe-mode-menu")
home()
need(not in_menu("Teste de fora", "fora"), "safe mode shows an app installed from outside")
tap(BAR)
find("Notificação: Modo de segurança: só o que veio com o sistema. Reinicie para sair.")
shot("safe-mode-notification")
key("KEYCODE_BACK")
step("Shield Boot: the screen says the kernel; held, the menu; safe mode shows only what came with the system")
restart("--ez", "boot_menu", "true")
find("Menu de inicialização", 90)
tap("Núcleo de reserva (do APK)")
enter()
app("Configurações")
scroll("Sobre")
tap("Sobre")
find("Cópia de reserva do app")
find("Em uso porque: escolhido no menu")
shot("about-kernel-reserve")
home()
step("Shield Boot: the backup kernel of the APK, chosen in the menu")
adb("logcat", "-c")
restart()
boot_animation("boot-animation")
enter()
need(in_menu("Teste de fora", "fora"), "after a normal start the app installed from outside is missing")  # all of it again
tap(BAR)
time.sleep(1)
need(not on_screen("Notificação: Modo de segurança: só o que veio com o sistema. Reinicie para sair."), "safe mode stayed after restarting")
key("KEYCODE_BACK")
app("Configurações")
scroll("Sobre")
tap("Sobre")
find("Do pacote shield-kernel")  # the package again: the backup chosen once is not marked as failed
home()
adb("shell", f"rm {OUTSIDE}", check=True)
step("Shield Boot: restarting goes back to normal, with the kernel of the package")

# ---------- Shield Backup (after a restart: the command comes with the kernel package, which applies then) ----------
NOTE = "/home/ana/Documentos/nota-do-backup.txt"
open("/tmp/nota.txt", "w").write("segredo-do-backup-8x\n")
put("/tmp/nota.txt", f"{DATA}/rootfs{NOTE}")


def typed(field, s):
    """Types a text with symbols (a key of the backup): quoted for the shell of the phone."""
    tap(field)
    adb("shell", "input", "text", "'" + s + "'")
    time.sleep(0.4)


put("/tmp/praia.jpg", f"{DATA}/rootfs/home/ana/Midia/Viagem/mar-do-backup.jpg")  # an album, to choose inside it
# a regular account: its own backup only, with no Restaurar dados and no Trocar de conta (administrators only)
app("Configurações")
tap("Contas")
tap("Nova conta")
write("Nome de usuário", "cris")
write("Senha (mínimo 6 caracteres)", "segredo4")
write("Repita a senha", "segredo4")
key("KEYCODE_ESCAPE")
tap("Criar conta")
confirm_password()
find("Apagar cris")
switch_account("cris", "segredo4")
app("Shield Backup")
find("Bem-vindo ao Shield Backup", 40)
tap("Começar")
find("Fazer backup", 300)
need(not on_screen("Restaurar dados"), "a regular account sees Restaurar dados")
need(not on_screen("Trocar de conta") and not on_screen("Escolha as contas"), "a regular account chooses accounts")
shot("backup-conta-comum")
switch_account("ana", "segredo1")
# the administrator marks one or more accounts (its own marked at first)
app("Shield Backup")
find("Bem-vindo ao Shield Backup", 40)
tap("Começar")
find("Escolha as contas")
find("cris")
find("Continuar")
tap("cris")
find("Fazer backup de 2 contas")
shot("backup-varias-contas")
tap("cris")
find("Continuar")
home()
tap("Visão geral")  # closed, so the welcome comes back next time (nothing was chosen)
tap("Fechar Shield Backup")
home()
app("Configurações")
tap("Contas")
tap("Apagar cris")
tap("Apagar")
find("Confirme sua senha")
confirm_password()
time.sleep(3)
need(not on_screen("Apagar cris"), "the account cris was not deleted")
home()
step("Shield Backup: a regular account has no Restaurar dados nor Trocar de conta; the administrator marks several accounts")

app("Shield Backup")
find("Bem-vindo ao Shield Backup", 40)
shot("backup-boas-vindas")
tap("Começar")
find("Escolha as contas")
shot("backup-conta")
tap("Continuar")
seen_count = None
end = time.time() + 30
while time.time() < end and not seen_count:
    seen_count = next((n for n in nodes() if (n.get("text") or "").endswith("arquivos encontrados…")), None)
    if not seen_count and on_screen("Restaurar dados"): break
if seen_count: shot("backup-procurando")
find("Restaurar dados", 300)
shot("backup-inicio")
tap("Fazer backup")
find("O que vai no backup", 300)
find("Galeria")
find("Arquivos")
shot("backup-lista")


def desc_starts(prefix):
    return [n for n in nodes() if (n.get("content-desc") or "").startswith(prefix)]


# nothing is chosen at first, and no mark of its own on the right: an item goes in by what is chosen in it
need(not desc_starts("Tirar do backup") and not desc_starts("Pôr no backup"), "the items still have the mark on the right")
need(not [n for n in nodes() if (n.get("content-desc") or "").endswith(": no backup")], "an item starts in the backup")
shot("backup-nada-marcado")
scroll("Véu")
scroll("Ajustes do sistema")
need(not on_screen("shieldUI") and not on_screen("Atualizações do sistema"), "the data of the system itself is offered in the backup")
for _ in range(8):
    swipe(540, 1700, 540, 700)
tap_last("Fazer backup")
time.sleep(2)
need(not on_screen("Sua chave de segurança"), "Fazer backup with nothing chosen asked for a key")
for _ in range(8):  # back to the top of the list
    swipe(540, 700, 540, 1700)


# the Gallery: Cancelar and Selecionar at the bottom; the boxes only after a long touch
tap("Galeria")
find("Selecionar", 30)
need(not on_screen("Usar no backup") and not on_screen("Selecionar tudo"), "the Gallery opens without the boxes, with Cancelar and Selecionar")
shot("backup-galeria-escolher")
album = next((n for n in nodes() if re.fullmatch(r"\d+ itens|1 item", n.get("text") or "")), None)
if album:  # only with albums in Mídia
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", album.get("bounds")))
    adb("shell", "input", "swipe", *map(str, ((x1 + x2) // 2, (y1 + y2) // 2, (x1 + x2) // 2, (y1 + y2) // 2, 900)))
    time.sleep(0.8)
    find("Selecionar tudo", 10)
    need(desc_starts("Marcado: "), "a long touch on an album marks it with the square box")
    shot("backup-galeria-segurar")
    tap("Cancelar")  # the one at the top: out of choosing several
    need(not on_screen("Selecionar tudo"), "Cancelar at the top ends choosing several")
tap_last("Cancelar")  # at the bottom: back to the backup, nothing changed
find("O que vai no backup", 30)
# a photo chosen inside an album goes back to the backup, not to the start of the Gallery
tap("Galeria")
find("Selecionar", 30)
tap("Viagem")
tap("mar-do-backup.jpg", 30)
find("O que vai no backup", 30)
find("Tirar da lista: mar-do-backup.jpg", 10)
shot("backup-galeria-album-voltou")
tap("Tirar da lista: mar-do-backup.jpg")
need(not on_screen("Tirar da lista: mar-do-backup.jpg"), "the X takes the photo off the list")
tap("Galeria")  # Cancelar inside an album: back to the backup as well
find("Selecionar", 30)
tap("Viagem")
find("mar-do-backup.jpg", 30)
tap_last("Cancelar")
find("O que vai no backup", 30)
# Arquivos opens on the home screen of the file manager, as the app is; a tap on a file takes it to the backup
tap("Arquivos")
find("Selecionar", 30)
find("Documentos")
need(not on_screen("Lixeira") and not on_screen("Cofre"), "the start of the choice shows what stays out of the backup")
need(not desc_starts("Desmarcado: ") and not on_screen("Selecionar tudo"), "no marks before a long touch")
shot("backup-arquivos-inicio")
tap("Documentos")
find("nota-do-backup.txt", 20)
tap("nota-do-backup.txt")
find("O que vai no backup", 30)
find("Tirar da lista: nota-do-backup.txt", 10)
shot("backup-arquivos-lista")
# several: a long touch shows round marks, Selecionar tudo and Cancelar at the top
tap("Arquivos")
find("Documentos", 30)
hold("Documentos")
find("Selecionar tudo", 10)
find("Marcado: Documentos", 10)
shot("backup-arquivos-varios")
tap("Selecionar tudo")
find("Remover tudo", 10)  # choosing for a backup
tap("Cancelar")  # the top one comes first
need(not on_screen("Selecionar tudo"), "Cancelar at the top ends choosing several")
hold("Documentos")
find("Marcado: Documentos", 10)
tap("Selecionar")
find("O que vai no backup", 30)
find("Tirar da lista: Documentos", 10)  # the folder takes the place of the file inside it
need(not on_screen("Tirar da lista: nota-do-backup.txt"), "a folder chosen takes the place of the files chosen inside it")
tap("Tirar da lista: Documentos")
need(not on_screen("Tirar da lista: Documentos"), "the X takes the item off the list")
need([n for n in nodes() if (n.get("content-desc") or "") == "Arquivos: fora do backup"], "with the last file off the list, Files is still in the backup")
tap("Arquivos")  # the note again: it is what the restore brings back
find("Documentos", 30)
tap("Documentos")
tap("nota-do-backup.txt", 20)
find("Tirar da lista: nota-do-backup.txt", 30)
# the Véu: its parts right below it, square boxes with the names beside them (no list at the bottom)
scroll("Véu")
tap("Véu")
find("Favoritos", 20)
need(not on_screen("Pronto"), "the parts of the Véu open below it, not in a list at the bottom")
shot("backup-veu-sanfona")
need(desc_starts("Marcado: ") or desc_starts("Desmarcado: "), "the rows of the list say whether they are checked")
if not on_screen("Remover tudo"):
    tap("Selecionar tudo")
find("Remover tudo", 10)
need(not on_screen("Tirar tudo"), "the backup still says Tirar tudo")
scroll("Torrents")
need(not desc_starts("Desmarcado: "), "Selecionar tudo checks every row")
shot("backup-veu-tudo")
tap("Véu") if on_screen("Véu") else None
# the system settings: Aparência, Conta, Contas, Idioma e região and Privacidade
scroll("Ajustes do sistema")
tap("Ajustes do sistema")
for t in ("Aparência", "Conta", "Contas", "Idioma e região", "Privacidade"):
    scroll(t)
find("Desmarcado: Conta")  # nothing is chosen at first
find("Desmarcado: Contas")
for t in ("Aparência", "Conta", "Idioma e região", "Privacidade"):  # one's own password goes without an administrator
    scroll(t)
    tap(t)
    find("Marcado: " + t, 10)
find("Desmarcado: Contas")  # the other accounts: only when chosen (ana is an administrator, so the row is there)
shot("backup-sistema-partes")
KEY_SAYS = "Essa é sua chave de segurança, salve em um lugar seguro e não compartilhe com ninguém."
REMEMBER = "Você não poderá recuperar sem essa chave de segurança!"


def check_key(k):
    need(len(k) == 20 and " " not in k and sum(ch in "!#$%&*+-=?@^_~" for ch in k) >= 4 and sum(ch.isdigit() for ch in k) >= 2,
         f"the key is not 20 letters, digits and symbols on one line: {k!r}")


def key_dialog():
    """Fazer backup until a key without % ("input text" reads %s as a space): the key, on one line."""
    for attempt in range(6):
        for _ in range(8):  # the button is at the end of the list
            swipe(540, 1700, 540, 700)
        tap_last("Fazer backup")
        find("Sua chave de segurança", 30)
        find(KEY_SAYS)
        find("Copiar")
        k = find("Chave de segurança").get("text") or ""
        check_key(k)
        if "%" not in k: return k
        tap("Cancelar")
    raise SystemExit("FAILED: every key had a %")


key_text = key_dialog()
shot("backup-chave")
need(on_screen("Prosseguir") and on_screen("Cancelar"), "Prosseguir and Cancelar under the key")
tap("Prosseguir")
find("Lembre-se")
find(REMEMBER)
shot("backup-lembre-se")
tap("Cancelar")  # nothing is made: back to the list, where it was (the title may be scrolled away)
find("Ajustes do sistema", 10)
need(not on_screen("Lembre-se") and not on_screen("Sua chave de segurança"), "Cancelar in Lembre-se did not close it")
need(not [f for f in adb("shell", f"ls {DATA}/rootfs/home/ana/Backup/").decode().split() if f.startswith("backup-ana-")],
     "Cancelar in Lembre-se made a backup")
key_text = key_dialog()
tap("Prosseguir")
find("Lembre-se")
tap("Anotei a chave")
end = time.time() + 30
while time.time() < end and not any((n.get("text") or "").startswith("Copiando") for n in nodes()):
    if on_screen("Backup salvo"): break
    time.sleep(0.3)
shot("backup-copiando")
find("Backup salvo", 600)
shot("backup-salvo")
sbk = adb("shell", f"ls {DATA}/rootfs/home/ana/Backup/").decode().split()
sbk = [f for f in sbk if f.startswith("backup-ana-") and f.endswith(".sbk")]
need(sbk, "no backup-ana-*.sbk in ~/Backup")
need(b"segredo-do-backup-8x" not in adb("shell", f"cat {DATA}/rootfs/home/ana/Backup/{sbk[0]}"), "the backup has the text of a file in clear")
# in Files, a backup is not text: a menu with Copiar and Compactar, not the notes
app("Arquivos")
scroll("Backup")
tap("Backup")
tap(sbk[0], 20)
find("Compactar")
need(on_screen("Copiar") and not on_screen("Notas"), "a backup opened as text")
shot("files-sbk-menu")
tap("Copiar")
find("Colar aqui")
tap("Cancelar")
home()
tap("Visão geral")
tap("Fechar Arquivos")
home()
app("Shield Backup")
find("Concluir", 20)
step("Shield Backup: welcome, account, search, the list with icons, choosing in the Gallery, the Véu checklist, the key and the encrypted file")

adb("shell", f"rm {DATA}/rootfs{NOTE}")
tap("Concluir")
need(b"No such file" in adb("shell", f"ls {DATA}/rootfs/data/System/ana/app-backup/chaves.tsv 2>&1"), "the key of the backup was kept on this phone")
tap("Restaurar dados")
tap(sbk[0], 30)
find("Chave de segurança")
typed("Chave", "AAAAA BBBBB CCCCC DDDDD")
tap("Abrir")
find("Chave incorreta ou arquivo danificado", 120)
shot("backup-chave-errada")
need(not exists(NOTE, 2), "a wrong key wrote something")
tap("Tentar de novo")
typed("Chave", key_text[:10] + " " + key_text[10:])
tap("Abrir")
find("O que restaurar", 120)
shot("backup-restaurar-lista")
made = next((n.get("text") or "" for n in nodes() if (n.get("text") or "").startswith("Backup de ana")), "")
need(made and not re.search(r"\d{9,}$", made), "O que restaurar shows a number in place of the date: " + made)
scroll("Restaurar")
tap_last("Restaurar")
find("Restaurar agora?")
# only the title, and the buttons side by side: Cancelar on the left, Restaurar on the right
need(not on_screen("Favoritos, histórico e atalhos do Véu são somados aos de agora. Os outros arquivos com o mesmo nome são substituídos pelos do backup."), "the restore notice still has the text under the title")
box = lambda n: list(map(int, re.findall(r"\d+", n.get("bounds"))))
no_b = box([n for n in nodes() if match(n, "Cancelar")][-1])
yes_n = [n for n in nodes() if match(n, "Restaurar")]  # the one of the page is behind the notice
yes_n.sort(key=lambda n: abs((box(n)[1] + box(n)[3]) - (no_b[1] + no_b[3])))
yes_b = box(yes_n[0])
need(abs((no_b[1] + no_b[3]) - (yes_b[1] + yes_b[3])) < 20 and no_b[2] <= yes_b[0], f"Cancelar and Restaurar are not side by side: {no_b} {[box(n) for n in yes_n]}")
shot("backup-aviso-restaurar")
tap_node(yes_n[0])
# the line under the bar: what is coming back ("Arquivos  ›  Documentos/nota-do-backup.txt"), on one line
end = time.time() + 120
named = None
while time.time() < end and not named and not on_screen("Dados restaurados"):
    named = next((n for n in nodes() if "  ›  " in (n.get("text") or "")), None)
    time.sleep(0.3)
if named: shot("backup-restaurando-nome")
need(named or on_screen("Dados restaurados"), "the restore did not say what is coming back")
find("Dados restaurados", 600)
# a restore always ends with a restart, the only way out: init applies the rest before the start animation ends
find("É necessário reiniciar", 30)
find("O sistema irá reiniciar para aplicar todas as alterações.")
shot("backup-reiniciar")
need(not on_screen("Concluir"), "the restart notice has more than Reiniciar")
key("KEYCODE_BACK")
time.sleep(1)
need(on_screen("É necessário reiniciar"), "Back closed the restart notice")
need(exists(NOTE), "the file did not come back")
need(b"segredo-do-backup-8x" in adb("shell", f"cat {DATA}/rootfs{NOTE}"), "the file came back changed")
tap("Reiniciar")
enter()
need(exists(NOTE), "the file did not stay after the restart")
need(b"No such file" in adb("shell", f"ls {DATA}/rootfs/var/lib/shield-backup/pendente 2>&1"), "what the restore left was not applied at the start")
# the key is asked every time: nothing keeps it on this phone
app("Shield Backup")
find("Restaurar dados", 300)
tap("Restaurar dados")
tap(sbk[0], 30)
find("Digite a chave de 20 caracteres que apareceu quando o backup foi feito.", 30)
shot("backup-chave-de-novo")
tap("Cancelar")
# deleting: a long touch selects, Excluir asks first and deletes for good
find(sbk[0], 30)
hold(sbk[0])
find("Excluir (1)", 10)
find("Marcado: " + sbk[0], 10)
shot("backup-excluir")
tap("Excluir (1)")
find("Excluir 1 backup?", 10)
tap_last("Excluir")
find("Nenhum backup", 30)
need(not exists("/home/ana/Backup/" + sbk[0], 1), "the backup was not deleted")
home()
step("Shield Backup: a wrong key writes nothing; restoring brings back the deleted file, then the system restarts; the key is asked every time, and backups are deleted")

# automatic sync: the card opens below with Frequência de sincronização and its square boxes
app("Shield Backup")
if on_screen("Começar"):
    tap("Começar")
if on_screen("Escolha a conta"):
    tap("ana")
find("Sincronização automática", 300)
tap("Sincronização automática")
find("Frequência de sincronização", 20)
for t in ("24 horas", "1 Semana", "1 Mês", "Personalizado"):
    scroll(t)
shot("backup-sincronizacao")
# Selecionar items de backup: the list of Fazer backup, with its own title and Escolher
scroll("Selecionar items de backup")
tap("Selecionar items de backup")
find("Escolher", 120)
need(on_screen("Selecionar items de backup") and not on_screen("Fazer backup"), "the list for the sync has the title or the button of Fazer backup")
shot("backup-selecionar-items")
scroll("Escolher")
tap("Escolher")
time.sleep(1)
need(on_screen("Escolher"), "Escolher with nothing chosen left the list")
scroll("Ajustes do sistema")
tap("Ajustes do sistema")
scroll("Aparência")
tap("Aparência")
find("Marcado: Aparência", 10)
shot("backup-escolher")
scroll("Escolher")
tap("Escolher")
find("Frequência de sincronização", 30)
need(b"sistema" in adb("shell", f"cat {DATA}/rootfs/data/System/ana/app-backup/auto.selecao"), "Escolher did not keep what goes in the automatic backups")
for attempt in range(6):  # a key with % cannot be typed by "input text"
    scroll("Sincronização automática")
    tap_last("Sincronização automática")  # the switch
    find("Sua chave de segurança", 60)
    auto_key = find("Chave de segurança").get("text") or ""
    check_key(auto_key)
    if "%" not in auto_key: break
    tap("Cancelar")
tap("Prosseguir")
find("Lembre-se")
tap("Anotei a chave")
scroll("Fazer agora")
scroll("1 Semana")
tap("1 Semana")
find("Marcado: 1 Semana", 10)
need(not desc_starts("Marcado: 24 horas"), "one frequency at a time")
scroll("Personalizado")
tap("Personalizado")
typed("Dias", "3")
tap("Salvar")
scroll("Personalizado: a cada 3 dias")
shot("backup-sincronizacao-ligada")
need(b"frequencia=3" in adb("shell", f"cat {DATA}/rootfs/data/System/ana/app-backup/auto.conf"), "the frequency is kept for the system")
scroll("Fazer agora")
tap("Fazer agora")
AUTO = f"{DATA}/rootfs/home/ana/Backup/automatico.sbk"
end = time.time() + 300
while time.time() < end and not exists("/home/ana/Backup/automatico.sbk", 1):
    time.sleep(2)
need(exists("/home/ana/Backup/automatico.sbk", 1), "the automatic backup was not made")
need(b"segredo-do-backup-8x" not in adb("shell", f"cat {AUTO}"), "the automatic backup has the text of a file in clear")
NOTICE = f"{DATA}/rootfs/data/System/ana/shield-notify/avisos.tsv"
end = time.time() + 150  # the notifications read it once a minute
while time.time() < end and b"No such file" not in adb("shell", f"ls {NOTICE} 2>&1"):
    time.sleep(3)
need(b"No such file" in adb("shell", f"ls {NOTICE} 2>&1"), "the notice of the automatic backup was not shown")
shot("backup-sincronizacao-feita")
home()
step("Shield Backup: automatic sync with its frequency, the kept key, Fazer agora and the notification")

# ---------- the side buttons, the forced restart, recovery by itself and the memory of each app ----------
side_at = {}  # where each side button is (the panel always opens in the same place)
side_touched = 0.0  # when the panel was last touched: it goes away by itself 5 s later


def side_open():
    global side_touched
    swipe(x1 + 4, (y1 + y2) // 2, x1 + 450, (y1 + y2) // 2)
    side_touched = time.time()
    time.sleep(0.4)


def side_tap(t):
    """Taps a side button where it was seen. A look at the screen can take longer than the 5 s the panel waits, so
    near the end of them it waits for the panel to go away and opens it again (not on top of an open panel: the
    drag would start on one of its buttons)."""
    global side_touched
    if time.time() - side_touched > 3:
        time.sleep(max(0.0, side_touched + 5.8 - time.time()))
        side_open()
    adb("shell", "input", "tap", str(side_at[t][0]), str(side_at[t][1]))
    side_touched = time.time()
    time.sleep(0.6)


grip = find("Botões do aparelho")
x1, y1, x2, y2 = map(int, re.findall(r"\d+", grip.get("bounds")))
for _ in range(3):  # all four in one look at the screen (each look takes a while)
    side_open()
    for n in nodes():
        for t in ("Energia", "Volume +", "Volume −", "Recuperação"):
            if match(n, t):
                bx1, by1, bx2, by2 = map(int, re.findall(r"\d+", n.get("bounds")))
                side_at[t] = ((bx1 + bx2) // 2, (by1 + by2) // 2)
    if len(side_at) == 4:
        break
    time.sleep(6)  # closed again: open it anew
need(len(side_at) == 4, f"dragging the bar showed {sorted(side_at)}, not the four buttons")
shot("botoes-laterais")
adb("shell", "cmd", "media_session", "volume", "--stream", "3", "--set", "5")  # in the middle: + can go up
v0 = music_volume()
side_tap("Volume +")
shot("botoes-volume")  # right away: the level shows for 2 s, a look at the screen can take longer here
level = descs("Volume: ")
v1 = music_volume()
need(v0 < 0 or v1 == v0 + 1 or (v0 >= 15 and v1 == v0), f"volume + did not change the volume ({v0} -> {v1})")
print("       level seen:", bool(level))
side_tap("Volume −")
side_tap("Energia")
find("Deslize para cima para desbloquear", 20)
shot("botoes-energia-bloqueia")
enter()
step("side buttons: dragged open, volume + and − with the level, power locks")

launch("--es", "side", "forcar")  # the test: two fingers held on volume + and − (adb cannot)
find("Segure para forçar o reinício", 10)
shot("reinicio-forcado-anel")
boot_animation("reinicio-forcado")
enter()
step("side buttons: volume + and − held for 4 seconds restart at once")

find("Botões do aparelho")
side_touched = 0.0  # restarted since: the panel is closed
side_tap("Recuperação")
find("Reiniciar no modo de recuperação?")
shot("recuperacao-pergunta")
tap("Reiniciar")
find("Reparar o sistema", 90)
need(on_screen("Recuperação") and on_screen("Voltar"), "restarting into recovery did not open the recovery")
shot("recuperacao-pelo-botao")
tap("Voltar")
tap("Iniciar normalmente")
enter()
step("side buttons: Recuperação restarts straight into the recovery of Shield Boot")

for i in range(2):  # the interface breaks while starting, twice
    restart("--ez", "boot_fail", "true")
    up = time.time() + 30  # right after "am start" there is no process yet: that is not the crash
    while time.time() < up and not adb("shell", "pidof", PKG).strip():
        time.sleep(0.3)
    need(gone(), "the test start that breaks did not end the app")
restart()
text_with("não conseguiu iniciar 2 vezes seguidas", 90)
for t in ("Tentar iniciar normalmente", "Modo de segurança", "Núcleo de reserva (do APK)", "Reparar o sistema"):
    need(on_screen(t), f"'{t}' is not in the automatic recovery")
shot("recuperacao-automatica")
tap("Tentar iniciar normalmente")
enter()
adb("shell", "am", "force-stop", PKG)
restart()
find("Deslize para cima para desbloquear", 90)  # the count went back to zero: a normal start
need(not on_screen("Reparar o sistema"), "after starting well the recovery came back")
enter()
step("recovery by itself: two starts that break open the recovery, with why; starting well clears it")

app("Monitor")
find("Por aplicativo", 30)
starting("Shield OS: ", 30)
need(on_screen("Sistema (interface, núcleo e serviços)"), "the memory of the system is not in the list")
shot("monitor-ram")
home()
step("Monitor: the memory of Shield OS and of each app")

# ---------- Shield Transfer: a file from Android to Shield OS and one back, in two columns ----------
adb("shell", "appops", "set", PKG, "MANAGE_EXTERNAL_STORAGE", "allow")  # "Acesso a todos os arquivos", as the person would allow
open("/tmp/do-android.txt", "w").write("veio-do-android\n")
adb("shell", "mkdir", "-p", "/sdcard/Download")
adb("push", "/tmp/do-android.txt", "/sdcard/Download/do-android.txt", check=True)
adb("shell", "rm", "-f", "/sdcard/Download/do-shield.txt")
open("/tmp/do-shield.txt", "w").write("veio-do-shield\n")
put("/tmp/do-shield.txt", f"{DATA}/rootfs/home/ana/Documentos/do-shield.txt")
app("Transferência")
find("Armazenamentos", 30)
def columns_with(t):  # the rows of the two columns that show it (a row and its text are two nodes)
    return {int(re.findall(r"\d+", n.get("bounds"))[0]) < 540 for n in nodes() if match(n, t)}


need(columns_with("Shield OS") == {True, False} and columns_with("Android") == {True, False}, "the two columns do not both list Android and Shield OS")
need(on_screen("Sistema"), "the administrator does not see Sistema")
shot("transfer-inicio")
need(on_screen("Transferência") and not on_screen("Shield Transfer"), "the title is not Transferência")
need(not on_screen("Copiar para a direita") and not on_screen("Copiar para a esquerda"), "the arrows are still there")
tap("Android")
tap("Download", 30)
find("do-android.txt", 30)
tap("Shield OS")
tap("Documentos", 30)
find("do-shield.txt", 30)
hx, hy = center("Ajustar a largura das colunas")
need(abs(hx - 540) < 40, f"the columns are not the same width with Android open: the handle is at {hx}")
shot("transfer-colunas")


def drag(name, x, y):  # a long press on the row, then it goes to (x, y): the copy of Android's drag and drop
    fx, fy = center(name)
    adb("shell", "input", "draganddrop", str(fx), str(fy), str(x), str(y), "1500")
    time.sleep(1)


drag("do-android.txt", 810, 1700)  # onto the right column, Documentos open in it
need(exists("/home/ana/Documentos/do-android.txt"), "the dragged file of Android did not come to Shield OS")
need(b"veio-do-android" in adb("shell", f"cat {DATA}/rootfs/home/ana/Documentos/do-android.txt"), "the file of Android came changed")
drag("do-shield.txt", 270, 1700)  # and back onto the left column, Download open in it
end = time.time() + 40
while time.time() < end and b"veio-do-shield" not in adb("shell", "cat /sdcard/Download/do-shield.txt 2>/dev/null"):
    time.sleep(1)
need(b"veio-do-shield" in adb("shell", "cat /sdcard/Download/do-shield.txt 2>/dev/null"), "the dragged file of Shield OS did not go to Android")
shot("transfer-copiado")
swipe(hx, hy, hx + 200, hy)  # the handle in the middle: the left column gets wider
nx, _ = center("Ajustar a largura das colunas")
need(nx > hx + 100, f"the handle did not move: {hx} -> {nx}")
shot("transfer-alca")
home()
step("Transferência: Android and Shield OS side by side, a file dragged each way, the handle between the columns")

# ---------- Ajustes > Sobre > Restaurar: what goes, a backup first, the password, and the system starts again ----------
# without being downloaded (the system stays; accounts, files and programs of the people go, the backups are kept)
def sbks(folder):
    out = adb("shell", f"ls {DATA}/rootfs{folder} 2>/dev/null").decode("utf-8", "replace")
    return [l for l in out.split() if l.endswith(".sbk")]


backups = sbks("/home/ana/Backup")
need(backups, "there is no backup of the account before restoring")
need(b"yes" not in adb("shell", f"[ -e {DATA}/shieldos.zip ] && echo yes"), "the system zip is still on the phone before restoring")
app("Configurações")
scroll("Sobre")
tap("Sobre")
scroll("Restaurar")
need(not on_screen("Apagar tudo e reinstalar"), "Sobre still says Apagar tudo e reinstalar")
tap("Restaurar")
find("Você deseja restaurar todo o sistema?")
find("Você irá perder todos os dados como: conta, fotos e vídeos.")
for t in ("Contas e senhas", "Fotos e vídeos", "Arquivos e documentos", "Emails", "Cofre"):
    find(t)
shot("restaurar-lista")
scroll("Prosseguir")
for t in ("Programas que você instalou", "Digitais cadastradas", "Discos virtuais", "Ajustes do sistema"):
    scroll(t)
shot("restaurar-lista-fim")
tap("Prosseguir")
find("Fazer backup?")
find("Faça backup para poder recuperar os seus arquivos após restaurar.")
both = [n for n in nodes() if n.get("text") in ("Fazer backup", "Prosseguir")]
need(len(both) == 2, f"the two buttons are not there: {[n.get('text') for n in both]}")
tops = [re.findall(r"\d+", n.get("bounds"))[1] for n in both]
need(tops[0] == tops[1], "Fazer backup and Prosseguir are not side by side")
shot("restaurar-backup")
tap("Prosseguir")
find("Confirme sua senha", 20)
write("Senha", "segredo1")
tap("Confirmar")
find("Crie sua conta", 180)
shot("restaurar-conta")
need(not exists("/home/ana/Documentos/nota-do-backup.txt", 3), "the files of the account are still there after restoring")
need(exists("/etc/os-release", 3) and exists("/usr/share/applications/gallery.app", 3), "the system itself went away")
need(b"yes" not in adb("shell", f"[ -e {DATA}/shieldos.zip ] && echo yes"), "the system was downloaded again")
kept = sbks("/var/lib/shield-backup/guardados")
need(sorted(kept) == sorted(backups), f"the backups were not kept: {kept} (before: {backups})")
account(*PT)
find("Você pode mudar isso depois em Configurações.", 60)
tap("Continuar")
tap("Começar a usar")
find(MENU)
need(sorted(sbks("/home/ana/Backup")) == sorted(backups), "the kept backups did not go to the folder Backup of the new account")
step("Ajustes > Restaurar: the list, a backup first, the password; the system starts again without downloading and the backups stay")

# ---------- language change and new installation in English ----------
app("Configurações")
tap("Idioma e região")
tap("English")
confirm_password()
find("Language and region", 30)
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
software("Settings", "Apps", "Show system apps", "Camera")
scroll("Command-line tools")
shot("en-programs")
step("initial setup in English")

if logs():
    raise SystemExit("FAILED: the app crashed (see logcat.txt)")
print("\nALL STEPS PASSED")

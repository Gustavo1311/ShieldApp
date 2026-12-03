#!/usr/bin/env python3
"""Percorre a interface do Shield OS num emulador Android e salva capturas.
Uso: ui_test.py <app-debug.apk> <shieldos.zip> <pasta_capturas> <app-release.apk>"""
import os, re, subprocess, sys, time, urllib.request, zipfile
import imageio_ffmpeg
import xml.etree.ElementTree as ET

apk, rootfs, shots, release = sys.argv[1:5]
OLD = "https://github.com/Gustavo1311/ShieldApp/releases/download/build-39/ShieldApp-build-39.apk"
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


def on_screen(t):
    return any(match(n, t) for n in nodes())


def home():
    """Volta ate a tela inicial so com o botao Voltar."""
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
        shot("FALHA")
        logs()
        raise SystemExit("FALHOU: " + why)


def switch_account(name, password):
    home()
    tap(BAR)
    tap("Bloquear")
    swipe(500, 1500, 500, 600)
    find("Senha")
    key("KEYCODE_ESCAPE")
    time.sleep(1)
    shot("bloqueio-" + name)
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
        if not asked: shot("permissoes")
        want = r"don.t allow" if kind in refuse else r"while using the app"
        b = next((n for n in ns if re.fullmatch(want, n.get("text") or "", re.I)), None)
        if b is None: continue
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", b.get("bounds")))
        adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
        asked.append(kind)
        time.sleep(1)
    need(len(asked) == 3, f"permissions asked: {asked}")


def refused(what):
    """A refused permission shows a message at the bottom center, then the phone settings."""
    n = find(f"Permissão recusada: {what}. Abrindo as configurações do celular…", 6)
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    need(abs((x1 + x2) / 2 - 540) < 12 and y1 > 1800, f"message is not at the bottom center: {n.get('bounds')}")
    shot("permissao-recusada")
    time.sleep(3)
    need(b"com.android.settings" in adb("shell", "dumpsys activity activities | grep -i resumedactivity"), "phone settings did not open")
    shot("configuracoes-do-celular")


def term(line, wait=2):
    adb("shell", "input", "text", "'" + line.replace(" ", "%s") + "'")
    key("KEYCODE_ENTER")
    time.sleep(wait)


def exists(path, timeout=40):
    for _ in range(timeout):
        if b"yes" in adb("shell", f"[ -s '{DATA}/rootfs{path}' ] && echo yes"): return True
        time.sleep(1)
    return False


adb("root")
adb("wait-for-device")
time.sleep(2)
adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")  # aviso do Android na primeira tela cheia

# ---------- atualizacao a partir da versao publicada ----------
urllib.request.urlretrieve(OLD, "/tmp/old.apk")
adb("install", "/tmp/old.apk", check=True)
launch()
find("Idioma / Language", 60)
tap("Português")
tap("Continuar")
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
adb("shell", "am", "force-stop", PKG)
adb("install", "-r", release, check=True)
put(rootfs, f"{DATA}/shieldos.zip")
launch()
permissions()
unlock("segredo1")
find("Barra: Programas")
if on_screen("Barra: Terminal"):
    raise SystemExit("FALHOU: a barra personalizada se perdeu na atualizacao")
tap(MENU)
for a in ["Arquivos", "Terminal", "Editor de Texto", "Cofre", "Monitor", "Calculadora", "Programas", "Configurações", "Galeria", "Câmera", "Vídeo", "Música"]:
    find(a)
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
    raise SystemExit("FALHOU: travou na atualizacao")
step("atualiza do build-39 por cima, com conta, barra, arquivos e cofre preservados")
adb("shell", "am", "force-stop", PKG)
adb("uninstall", PKG, check=True)
time.sleep(20)  # o Android ainda encerra a tarefa antiga e mataria o processo novo

# ---------- instalacao nova em portugues ----------
adb("install", "-r", apk, check=True)
put(rootfs, f"{DATA}/shieldos.zip")
adb("logcat", "-c")
launch("--ez", "ui_test", "true")
find("Idioma / Language", 60)
tap("Português")
shot("idioma")
tap("Continuar")
permissions("audio", "location")
find("Crie sua conta", 90)
shot("conta")
account(*PT)
find("Você pode mudar isso depois em Configurações.", 60)
shot("aparencia-inicial")
tap("Continuar")
find("Começar a usar")
shot("privacidade-inicial")
tap("Começar a usar")
find(MENU)
shot("tela-inicial")
tap(MENU)
find("Calculadora")
shot("menu")
need(not on_screen("Barra: Arquivos"), "a barra aparece fora da tela inicial")
swipe(540, 900, 540, 1700)
find(MENU)
step("configuracao inicial em portugues; puxar o menu volta para a tela inicial")

tap("Barra superior")
find("Tema escuro: ligado")
shot("configuracoes-rapidas")
tap("Bloquear")
swipe(500, 1500, 500, 600)
write("Senha", "errada99")
tap("Entrar")
find("Senha incorreta")
write("Senha", "segredo1")
tap("Entrar")
find(MENU)
step("bloqueio recusa senha errada e aceita a certa")

# ---------- fotos, videos e musicas ----------
def make(*a):
    subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), "-y", "-loglevel", "error", *a], check=True)


def playing():
    return "state=PLAYING" in adb("shell", "dumpsys", "media_session").decode("utf-8", "replace") or "state=3" in adb("shell", "dumpsys", "media_session").decode("utf-8", "replace")


def pick(*names):
    """Escolhe arquivos no seletor do Android."""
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
    shot("seletor")
    tap("Select" if on_screen("Select") else "SELECT" if on_screen("SELECT") else "Open")


make("-f", "lavfi", "-i", "testsrc2=size=1600x1200", "-frames:v", "1", "/tmp/praia.jpg")
make("-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=30", "-f", "lavfi", "-i", "sine=440", "-t", "40", "-pix_fmt", "yuv420p", "/tmp/onda.mp4")
with open("/tmp/onda.mp4", "ab") as f:  # bloco vazio valido: passa do limite antigo de 32 MB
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
find("Buscar aplicativos")  # aberto pelo menu: volta para o menu
tap("Galeria")
tap("Importar do Android")
pick("praia.jpg", "onda.mp4")
find("onda.mp4", 60)
find("praia.jpg")
time.sleep(3)
shot("galeria")
tap("Novo álbum")
write("Nome do álbum", "Ferias")
tap("Criar")
time.sleep(1)
tap("praia.jpg")
find("Informações")
shot("foto")
tap("Informações")
time.sleep(2)
need(any("1600 × 1200" in (n.get("text") or "") and "JPG" in n.get("text") for n in nodes()), "informacoes da foto")
shot("foto-informacoes")
tap("Fechar")
tap("Renomear")
write("Novo nome", "_azul")
key("KEYCODE_ENTER")
find("praia_azul.jpg")
tap("Salvar no celular")
tap("Salvar")
time.sleep(4)
need(b"praia_azul.jpg" in adb("shell", "ls '/sdcard/Pictures/Shield OS'"), "foto nao foi salva no celular")
tap("Mover para álbum")
tap("Ferias")
find("Álbuns")
tap("Álbuns")
find("Ferias")
time.sleep(1)
shot("albuns")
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
find("Informações")  # aberto pela Galeria: volta para ela
home()
step("galeria: importar, album, informacoes, renomear, salvar, mover e video maior que 32 MB")

app("Vídeo")
find("onda.mp4")
time.sleep(1)
shot("video-lista")
home()
app("Música")
tap("Importar do Android")
pick("mar.mp3")
tap("Mar", 60)
time.sleep(3)
need(playing(), "a musica nao tocou")
tap("Tocando agora")
time.sleep(2)
shot("musica")
home()
need(playing(), "a musica parou ao sair do aplicativo")
key("KEYCODE_POWER")
time.sleep(8)
need(playing(), "a musica parou com a tela apagada")
key("KEYCODE_WAKEUP")
adb("shell", "wm", "dismiss-keyguard")
unlock("segredo1")
tap("Visão geral")
tap("Fechar Música")
time.sleep(1)
need(not playing(), "fechar a musica nao parou o som")
step("musica continua fora do aplicativo e com a tela apagada; fechar para")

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


need(len(saved()) == 1, f"foto nao foi salva: {saved()}")
tap("Grade")
tap("Trocar de câmera")
time.sleep(3)
tap("Tirar foto")
time.sleep(4)
need(len(saved()) == 2, "a camera da frente nao tirou foto")
tap("Vídeo")
time.sleep(3)
tap("Gravar vídeo")
refused("microfone")
adb("shell", "pm", "grant", PKG, "android.permission.RECORD_AUDIO", check=True)
key("KEYCODE_BACK")
time.sleep(3)
x, y = center("Gravar vídeo")
adb("shell", "input", "tap", str(x), str(y))
time.sleep(7)
shot("camera-gravando")
adb("shell", "input", "tap", str(x), str(y))
time.sleep(4)
vids = [f for f in saved() if f.endswith(".mp4")]
need(len(vids) == 1, f"video nao foi salvo: {saved()}")
adb("pull", f"{PHOTOS}/{vids[0]}", "/tmp/gravado.mp4", check=True)
probe = subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), "-i", "/tmp/gravado.mp4"], capture_output=True, text=True).stderr
need("Video:" in probe and "Audio:" in probe, "video sem imagem ou som: " + probe[-600:])


def camera_open():
    s = adb("shell", "dumpsys", "media.camera").decode("utf-8", "replace")
    m = re.search(r"Active Camera Clients:\s*\[(.*?)\]", s, re.S)
    need(m, "dumpsys da camera mudou: " + s[:600])
    return "PID" in m.group(1)


need(camera_open(), "a camera deveria estar ligada")
adb("shell", "settings", "put", "system", "user_rotation", "1")
time.sleep(4)
shot("camera-paisagem")
time.sleep(1)
x, y = center("Gravar vídeo")
adb("shell", "input", "tap", str(x), str(y))
time.sleep(4)
adb("shell", "settings", "put", "system", "user_rotation", "0")
time.sleep(4)
shot("camera-girou-gravando")
tap("Parar gravação")
time.sleep(3)
need(len(saved()) == 4, f"video girando nao foi salvo: {saved()}")
adb("shell", "settings", "put", "system", "user_rotation", "0")
time.sleep(3)
tap("Barra superior")
tap("Câmera: ligado")
confirm_password()
find("A câmera está desligada na privacidade do Shield OS.")
shot("camera-privacidade")
need(not camera_open(), "o interruptor nao desligou a camera")
tap("Barra superior")
tap("Câmera: desligado")
confirm_password()
find("Gravar vídeo")
tap("Barra superior")
tap("Bloquear")
time.sleep(2)
need(not camera_open(), "a camera ficou ligada com a tela bloqueada")
unlock("segredo1")
tap("Última foto")
find("Informações")
key("KEYCODE_BACK")
find("Gravar vídeo")  # aberta pela Camera: volta para ela
home()
step("camera: foto, frente e tras, video com som, privacidade e bloqueio")

# ---------- barra ----------
tap(MENU)
hold("Calculadora")
tap("Adicionar à barra")
key("KEYCODE_BACK")
find("Barra: Calculadora")
(ax, ay), (bx, _) = center("Barra: Arquivos"), center("Barra: Programas")
adb("shell", "input", "draganddrop", *map(str, (ax, ay, bx, ay, 1500)))
time.sleep(1)
if center("Barra: Arquivos")[0] <= center("Barra: Programas")[0]:
    shot("FALHA")
    raise SystemExit("FALHOU: arrastar nao mudou a ordem da barra")
hold("Barra: Terminal")
shot("barra-opcoes")
tap("Remover da barra")
time.sleep(1)
if on_screen("Barra: Terminal"):
    raise SystemExit("FALHOU: aplicativo continua na barra")
shot("barra-editada")
step("barra: adicionar, reorganizar e remover")

# ---------- arrastar para a tela inicial ----------
spot = center("Barra: Programas")
tap(MENU)
drag(center("Monitor"), (300, 1250))
find(MENU)
find("Monitor")
tap(MENU)
drag(center("Cofre"), (700, 1250))
need(on_screen("Monitor") and on_screen("Cofre") and on_screen(MENU), "arrastar para a tela inicial")
shot("tela-com-icones")
need(center("Monitor")[0] < center("Cofre")[0], "ordem dos icones")
drag(center("Cofre"), center("Monitor"))
need(center("Monitor")[0] > center("Cofre")[0], "reorganizar a tela inicial")
tap(MENU)
drag(center("Editor de Texto"), spot)
find("Barra: Editor de Texto")
drag(center("Barra: Editor de Texto"), (300, 1600))
need(on_screen("Editor de Texto") and not on_screen("Barra: Editor de Texto"), "passar da barra para a tela")
drag(center("Editor de Texto"), (540, 205))
need(not on_screen("Editor de Texto") and on_screen("Monitor"), "soltar em Remover")
tap("Monitor")
find("Processos")
home()
step("arrastar para a tela inicial e a barra, reorganizar e remover")

# ---------- arquivos ----------
with zipfile.ZipFile("/tmp/viagem.zip", "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("fotos/roteiro.txt", "praia")
app("Arquivos")  # cria as pastas do usuario
find("Documentos")
time.sleep(1)
put("/tmp/viagem.zip", f"{DATA}/rootfs/home/ana/Download/viagem.zip")
app("Arquivos")
for a in ["Download", "Mídia", "Documentos"]:
    find(a)
shot("arquivos")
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
shot("arquivos-selecao")
tap("Compactar")
find("Cancelar")
key("KEYCODE_ENTER")  # titulo e botao tem o mesmo texto
time.sleep(2)
find("Download.zip")
tap("viagem")
tap("fotos")
tap("roteiro.txt")
find("praia")
home()
if not on_screen("Tela inicial"):
    raise SystemExit("FALHOU: Voltar nao levou para a tela inicial")
step("pastas, extrair, compactar, selecionar, e Voltar leva a tela inicial")

tap("Visão geral")
find("Janela: Editor de Texto")
shot("janelas")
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
step("terminal na mesma sessao")

# ---------- Shield Tools ----------
for f in ["shield-tools", "shield-compiler"]:
    put(f"{os.path.dirname(rootfs)}/packages/{f}.spi", f"{DATA}/packages/{f}.spi")
app("Terminal")
term("clear")
term("hello-shield > ola.txt")
need(exists("/home/ana/ola.txt"), "command-line tools stopped working in the Terminal")
term("sudo spi install shield-tools")
term("segredo1", 5)
need(exists("/usr/bin/shield-tools") and exists("/usr/bin/shield-compiler"), "tools were not downloaded")
shot("ferramentas-baixadas")
term("shield-tools new contador counter")
code = f"{DATA}/rootfs/home/ana/contador/main.shield"
need(exists("/home/ana/contador/main.shield"), "project was not created")
good = adb("exec-out", "cat", code)
open("/tmp/bad.shield", "wb").write(good.replace(b"total = total + 1", b"total = totl + 1"))
put("/tmp/bad.shield", code)
term("clear")
term("shield-compiler contador", 5)
shot("erro-do-compilador")
need(not exists("/home/ana/contador/build/run", 3), "code with a mistake was compiled")
open("/tmp/good.shield", "wb").write(good)
put("/tmp/good.shield", code)
term("clear")
term("shield-tools run contador", 5)
find("Total: 0")
tap("+1")
find("Total: 1")
shot("aplicativo-criado")
key("KEYCODE_BACK")
find("Terminal")
term("shield-tools install contador", 4)
if not exists("/usr/lib/apps/contador.run", 6): term("segredo1", 5)
need(exists("/usr/lib/apps/contador.run"), "app was not installed")
shot("aplicativo-instalado")
term("clear")
term("shield-tools new tarefas todo")
term("shield-tools run tarefas", 5)
write("New task", "leite")
tap("Add")
find("leite")
write("New task", "pao")
find("pao")
shot("lista-de-tarefas")
tap("Add")
tap("leite")
time.sleep(1)
need(not on_screen("leite") and on_screen("pao"), "tapping an item did not remove it")
home()
tap(MENU)
need(not on_screen("hello-shield") and not on_screen("sysinfo"), "command-line tools are in the menu")
shot("menu-com-aplicativo-criado")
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

# ---------- instalador ----------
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
shot("instalador-1")
tap("Continuar")
find("Padrão do sistema")
shot("instalador-2")
tap("Outra pasta…")
tap("Documentos")
find("/home/ana/Documentos")
shot("instalador-pasta")
tap("Instalar nesta pasta")
find("/home/ana/Documentos/hello-shield")
tap("Instalar")
confirm_password()
find("hello-shield foi instalado", 40)
shot("instalador-3")
tap("Abrir")
time.sleep(4)
shot("programa-em-outra-pasta")
step("instalador pergunta a pasta e o programa abre dela")

app("Programas")
scroll("shield-utils")
tap("shield-utils")
find("Permissões")
tap("Sensores")
confirm_password()
time.sleep(4)
if not any(match(n, "Sensores") and n.get("checked") == "true" for n in nodes()):
    shot("FALHA")
    raise SystemExit("FALHOU: permissao nao foi concedida")
step("permissao com senha de administrador")

app("Configurações")
find("Aparência")
shot("configuracoes")
tap("Privacidade")
tap("Localização")
confirm_password()
find("Localização ligada")
app("Terminal")
term("location", 0)
refused("localização")
key("KEYCODE_BACK")
time.sleep(2)
app("Configurações")
key("KEYCODE_BACK")
tap("Aparência")
tap("Tema escuro")
find("Cor Verde")
shot("tema-claro")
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
app("Monitor")
find("Processos")
shot("monitor")
app("Calculadora")
for k in ["7", "×", "6", "="]:
    tap(k)
find("42")
step("cofre, monitor e calculadora")

adb("shell", "settings", "put", "system", "user_rotation", "1")
time.sleep(2)
home()
shot("paisagem-inicial")
tap(MENU)
shot("paisagem-menu")
tap("Arquivos")
find("Download")
shot("paisagem-arquivos")
adb("shell", "settings", "put", "system", "user_rotation", "0")
time.sleep(2)
step("paisagem")

key("KEYCODE_POWER")
time.sleep(1)
key("KEYCODE_WAKEUP")
adb("shell", "wm", "dismiss-keyguard")
unlock("segredo1")
step("bloqueia quando a tela apaga")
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
    raise SystemExit("FALHOU: a barra nao foi lembrada")
need(on_screen("Monitor") and on_screen("Cofre"), "a tela inicial nao foi lembrada")
app("Cofre")
find("Cofre trancado")
step("dados e barra preservados, cofre trancado apos reiniciar")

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
step("aplicativo removido nao volta sozinho e pode ser reinstalado")
tap("Visão geral")
tap("Fechar Calculadora")
adb("shell", f"echo x >> {DATA}/rootfs/usr/lib/apps/calculator.dex", check=True)
app("Calculadora")
find("Aplicativo recusado")
tap("Fechar")
step("codigo adulterado e recusado")

# ---------- contas ----------
app("Configurações")
tap("Contas")
tap("Nova conta")
write("Nome de usuário", "bia")
write("Senha (mínimo 6 caracteres)", "segredo2")
write("Repita a senha", "segredo2")
key("KEYCODE_ESCAPE")
shot("nova-conta")
tap("Criar conta")
confirm_password()
find("Apagar bia")
shot("contas")
switch_account("bia", "segredo2")
need(on_screen("Barra: Terminal") and not on_screen("Monitor"), "a conta nova herdou a tela da outra")
tap(MENU)
hold("Calculadora")
find("Adicionar à barra")
need(not on_screen("Desinstalar"), "conta comum ve Desinstalar")
key("KEYCODE_BACK")
app("Programas")
tap("Calculadora")
find("Só uma conta administradora instala e remove programas.")
shot("conta-comum-programas")
app("Configurações")
tap("Privacidade")
tap("Localização")
find("Só para administradores")
shot("conta-comum")
tap("Fechar")
switch_account("ana", "segredo1")
app("Configurações")
tap("Contas")
tap("Apagar bia")
tap("Apagar")
find("Confirme sua senha")  # sempre pede, mesmo confirmada ha pouco
confirm_password()
time.sleep(3)
need(not on_screen("bia"), "conta nao foi apagada")
step("contas: criar, trocar, limites da conta comum e apagar")

# ---------- digital (simulada pelo emulador) ----------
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
    need(False, "o emulador nao cadastrou a digital: " + str(texts))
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
    shot("biometria-ligar")
    write("Senha", "segredo1")
    tap("Continuar")
    time.sleep(2)
    finger()
    time.sleep(2)
    need(checked(kind), kind + " nao ligou")
    shot("biometria")
    tap(BAR)
    tap("Bloquear")
    swipe(500, 1500, 500, 600)
    time.sleep(2)
    shot("biometria-desbloqueio")
    finger(2)
    need(not on_screen(kind), "dedo desconhecido desbloqueou")
    finger()
    find(kind)
adb("shell", "input", "keyevent", "KEYCODE_HOME")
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
key("KEYCODE_BACK")  # fecha o pedido de digital
time.sleep(1)
key("KEYCODE_ESCAPE")
shot("bloqueio-completo")
adb("shell", "settings", "put", "system", "user_rotation", "1")
time.sleep(2)
shot("bloqueio-completo-paisagem")
adb("shell", "settings", "put", "system", "user_rotation", "0")
time.sleep(2)
# depois de reiniciar, so a digital forte vale para entrar
adb("shell", "am", "force-stop", PKG)
launch("--ez", "ui_test", "true")
find("Deslize para cima para desbloquear", 60)
swipe(500, 1500, 500, 600)
finger()
find(MENU)
adb("shell", "locksettings", "clear", "--old", "1234")
step("digital desbloqueia e inicia a sessao")

# ---------- troca de idioma e instalacao nova em ingles ----------
app("Configurações")
tap("Idioma")
tap("English")
confirm_password()
find("Settings", 30)
shot("idioma-trocado")
MENU, SAVE_DISCARD = "App menu", "Discard"
app("Files")
find("Downloads")
shot("en-arquivos")
step("troca de idioma nas configuracoes")
if logs():
    raise SystemExit("FALHOU: o app travou (veja logcat.txt)")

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
shot("en-conta")
account(*EN)
find("You can change this later in Settings.", 60)
shot("en-aparencia")
tap("Continue")
tap("Start using")
find(MENU)
shot("en-inicial")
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
shot("en-programas")
step("configuracao inicial em ingles")

if logs():
    raise SystemExit("FALHOU: o app travou (veja logcat.txt)")
print("\nTODOS OS PASSOS PASSARAM")

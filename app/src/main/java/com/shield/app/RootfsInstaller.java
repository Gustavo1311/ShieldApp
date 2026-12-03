package com.shield.app;

import android.content.Context;

import com.shield.app.ui.T;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Instala o Shield OS na area privada do app.
 * No primeiro uso baixa o shieldos.zip da pagina de Releases do GitHub, confere o
 * tamanho e o SHA-256 contra os valores gravados no APK (assets/rootfs.info),
 * extrai e confere o SHA-256 de cada arquivo contra /boot/SHA256SUMS.
 */
final class RootfsInstaller {
    interface Log {
        void line(String s);
        void progress(int pct);
    }

    private static final String INFO_ASSET = "rootfs.info";
    private static final long MAX_SIZE = 64L * 1024 * 1024;

    /** URL, SHA-256 e tamanho esperados do shieldos.zip (gerados no build). */
    static final class Info {
        String url = "", sha256 = "", appkey = "";
        long size = -1;
    }

    static Info readInfo(Context ctx) throws IOException {
        Info info = new Info();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(ctx.getAssets().open(INFO_ASSET), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String k = line.substring(0, eq).trim(), v = line.substring(eq + 1).trim();
                if (k.equals("url")) info.url = v;
                else if (k.equals("sha256")) info.sha256 = v.toLowerCase();
                else if (k.equals("appkey")) info.appkey = v;
                else if (k.equals("size")) info.size = Long.parseLong(v);
            }
        }
        if (!info.url.startsWith("https://") || info.sha256.length() != 64 || info.size <= 0)
            throw new IOException(T.t("rootfs.info inválido no APK"));
        return info;
    }

    private static HttpURLConnection connect(String from) throws IOException {
        String url = from;
        for (int hop = 0; ; hop++) {
            // HTTPS only; GitHub redirects to its file server
            if (!url.startsWith("https://") || hop > 5) throw new IOException(T.t("redirecionamento inválido"));
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "ShieldApp/1.0");
            int code = c.getResponseCode();
            if (code == 200) return c;
            c.disconnect();
            if (code < 300 || code >= 400 || c.getHeaderField("Location") == null) throw new IOException("HTTP " + code + " " + from);
            url = new URL(new URL(url), c.getHeaderField("Location")).toString();
        }
    }

    /** Extra package from the same Release as the system. */
    static byte[] fetchPackage(Context ctx, File base, String name) throws IOException {
        File local = new File(base, "packages/" + name + ".spi");  // automated tests run before the Release exists
        boolean debug = (ctx.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (debug && local.exists()) return java.nio.file.Files.readAllBytes(local.toPath());
        String url = readInfo(ctx).url;
        HttpURLConnection c = connect(url.substring(0, url.lastIndexOf('/') + 1) + name + ".spi");
        try (InputStream in = c.getInputStream()) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
                if (out.size() > 8 * 1024 * 1024) throw new IOException(T.t("arquivo maior que o esperado"));
            }
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    /** Baixa o zip para destino, conferindo tamanho e SHA-256. */
    static void download(Info info, File dest, Log log) throws IOException {
        File part = new File(dest.getPath() + ".part");
        HttpURLConnection c = connect(info.url);
        MessageDigest md = sha256();
        long total = 0;
        int lastPct = -1;
        try (InputStream in = new BufferedInputStream(c.getInputStream()); OutputStream os = new FileOutputStream(part)) {
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) {
                total += r;
                if (total > info.size || total > MAX_SIZE) throw new IOException(T.t("arquivo maior que o esperado"));
                os.write(buf, 0, r);
                md.update(buf, 0, r);
                int pct = (int) (total * 100 / info.size);
                if (pct > lastPct) {
                    log.progress(pct);
                    lastPct = pct;
                }
            }
        } finally {
            c.disconnect();
        }
        String got = hex(md.digest());
        if (total != info.size || !got.equals(info.sha256)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException(T.t("o arquivo baixado foi recusado porque não é o esperado"));
        }
        if (!part.renameTo(dest)) throw new IOException(T.t("não foi possível salvar ") + dest);
    }

    private RootfsInstaller() {}

    static File rootfs(File base) {
        return new File(base, "rootfs");
    }

    static boolean isInstalled(File base) {
        return new File(base, ".installed").exists() && new File(rootfs(base), "etc/os-release").exists();
    }

    /** Instala ou atualiza o sistema. Retorna um aviso para a pessoa, ou null. */
    static String install(Context ctx, File base, Log log) throws IOException {
        File root = rootfs(base);
        File marker = new File(base, ".installed");
        Info info = readInfo(ctx);
        if (isInstalled(base)) {
            if (new String(java.nio.file.Files.readAllBytes(marker.toPath()), StandardCharsets.UTF_8).trim().equals(info.sha256)) return null;
            File zip = new File(base, "shieldos.zip");
            try {
                if (!zip.exists() || !fileHash(zip).equals(info.sha256)) {
                    log.line(T.t("Baixando a atualização do sistema…"));
                    download(info, zip, log);
                }
            } catch (IOException e) {
                return T.t("Há uma atualização do sistema. Conecte à internet e abra o app de novo.");
            }
            log.line(T.t("Atualizando o sistema…"));
            update(root, zip);
            writeMarker(marker, info.sha256);
            //noinspection ResultOfMethodCallIgnored
            zip.delete();
            return null;
        }
        //noinspection ResultOfMethodCallIgnored
        base.mkdirs();
        File zip = new File(base, "shieldos.zip");
        // um zip deixado por uma instalacao interrompida so vale se for exatamente o esperado
        if (!zip.exists() || !fileHash(zip).equals(info.sha256)) {
            log.line(T.t("Baixando o sistema do GitHub…"));
            download(info, zip, log);
        }
        log.line(T.t("Instalando o sistema…"));
        deleteTree(root);
        if (!root.mkdirs() && !root.isDirectory()) throw new IOException(T.t("não foi possível criar ") + root);
        String rootCanon = root.getCanonicalPath();
        Map<String, String> hashes = new HashMap<>();
        byte[] buf = new byte[65536];
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                File out = new File(root, e.getName());
                String canon = out.getCanonicalPath();
                // protecao contra "zip slip": nada pode sair da raiz
                if (!canon.equals(rootCanon) && !canon.startsWith(rootCanon + File.separator)) {
                    throw new IOException(T.t("entrada inválida no zip:") + " " + e.getName());
                }
                if (e.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null) parent.mkdirs();
                MessageDigest md = sha256();
                try (OutputStream os = new FileOutputStream(out)) {
                    int r;
                    while ((r = zis.read(buf)) > 0) {
                        os.write(buf, 0, r);
                        md.update(buf, 0, r);
                    }
                }
                hashes.put("/" + e.getName(), hex(md.digest()));
            }
        }
        File sums = new File(root, "boot/SHA256SUMS");
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(sums), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                int sp = line.indexOf("  ");
                if (sp != 64) continue;
                String want = line.substring(0, 64), path = line.substring(66);
                String got = hashes.get(path);
                if (!want.equals(got)) throw new IOException(T.t("arquivo corrompido:") + " " + path);
            }
        }
        writeMarker(marker, info.sha256);
        // o zip ja foi extraido e conferido: libera o espaco
        //noinspection ResultOfMethodCallIgnored
        zip.delete();
        return null;
    }

    private static void writeMarker(File marker, String sha) throws IOException {
        try (OutputStream os = new FileOutputStream(marker)) {
            os.write(sha.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Arquivos que pertencem ao sistema. Todo o resto e da pessoa e so e criado se faltar. */
    private static final String[] SYSTEM = {"bin/", "sbin/", "boot/", "etc/init.d/", "etc/skel/", "etc/os-release", "etc/issue",
            "etc/motd", "etc/profile", "etc/spi/preinstall", "etc/spi/trusted.d/shield-official.pub", "var/cache/spi/"};

    private static boolean isSystem(String name) {
        if (name.equals("boot/kernel.cfg")) return false;
        for (String s : SYSTEM) if (s.endsWith("/") ? name.startsWith(s) : name.equals(s)) return true;
        return false;
    }

    /**
     * Atualiza um sistema ja instalado sem tocar em contas, arquivos, cofre e configuracoes.
     * O zip ja foi conferido contra o SHA-256 do APK. Pode ser repetido se for interrompido.
     */
    private static void update(File root, File zip) throws IOException {
        String canonRoot = root.getCanonicalPath() + File.separator;
        File meta = new File(root, "var/lib/meta.db");
        Map<String, String> perms = new java.util.LinkedHashMap<>();
        readPerms(new FileInputStream(meta), perms, null);
        File[] old = new File(root, "var/cache/spi").listFiles();
        if (old != null) for (File f : old) deleteTree(f);
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            ZipEntry e;
            byte[] buf = new byte[65536];
            while ((e = zis.getNextEntry()) != null) {
                String name = e.getName();
                File out = new File(root, name);
                if (!(out.getCanonicalPath() + File.separator).startsWith(canonRoot)) throw new IOException(T.t("entrada inválida no zip:") + " " + name);
                if (e.isDirectory()) {
                    out.mkdirs();
                } else if (name.equals("var/lib/meta.db")) {
                    java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                    int r;
                    while ((r = zis.read(buf)) > 0) b.write(buf, 0, r);
                    readPerms(new java.io.ByteArrayInputStream(b.toByteArray()), perms, "novo");
                } else if (isSystem(name) || !out.exists()) {
                    File parent = out.getParentFile(), tmp = new File(out.getPath() + ".upd");
                    if (parent != null) parent.mkdirs();
                    try (OutputStream os = new FileOutputStream(tmp)) {
                        int r;
                        while ((r = zis.read(buf)) > 0) os.write(buf, 0, r);
                    }
                    if (!tmp.renameTo(out)) throw new IOException(T.t("não foi possível atualizar ") + name);
                }
            }
        }
        File tmp = new File(meta.getPath() + ".upd");
        try (OutputStream os = new FileOutputStream(tmp)) {
            for (Map.Entry<String, String> p : perms.entrySet()) os.write((p.getValue() + p.getKey() + "\n").getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(meta)) throw new IOException(T.t("não foi possível atualizar as permissões"));
    }

    /** Linhas "modo uid gid /caminho". As novas so valem para o sistema ou para caminhos ineditos. */
    private static void readPerms(InputStream in, Map<String, String> perms, String fresh) throws IOException {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String l;
            while ((l = br.readLine()) != null) {
                int p = l.indexOf(" /");
                if (l.startsWith("#") || p < 0) continue;
                String path = l.substring(p + 1);
                if (fresh == null || !perms.containsKey(path) || isSystem(path.substring(1))) perms.put(path, l.substring(0, p + 1));
            }
        }
    }

    private static String fileHash(File f) throws IOException {
        MessageDigest md = sha256();
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) md.update(buf, 0, r);
        }
        return hex(md.digest());
    }

    static void factoryReset(File base) {
        deleteTree(base);
    }

    static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.isDirectory() ? f.listFiles() : null;
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }
}

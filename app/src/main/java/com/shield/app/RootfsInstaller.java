package com.shield.app;

import android.content.Context;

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
    }

    private static final String INFO_ASSET = "rootfs.info";
    private static final long MAX_SIZE = 64L * 1024 * 1024;

    /** URL, SHA-256 e tamanho esperados do shieldos.zip (gerados no build). */
    static final class Info {
        String url = "", sha256 = "";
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
                else if (k.equals("size")) info.size = Long.parseLong(v);
            }
        }
        if (!info.url.startsWith("https://") || info.sha256.length() != 64 || info.size <= 0)
            throw new IOException("rootfs.info invalido no APK");
        return info;
    }

    /** Baixa o zip para destino, conferindo tamanho e SHA-256. */
    static void download(Info info, File dest, Log log) throws IOException {
        File part = new File(dest.getPath() + ".part");
        String url = info.url;
        HttpURLConnection c = null;
        for (int hop = 0; ; hop++) {
            // so HTTPS; o GitHub redireciona para o servidor de arquivos dele
            if (!url.startsWith("https://") || hop > 5) throw new IOException("redirecionamento invalido");
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "ShieldApp/1.0");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                url = new URL(new URL(url), c.getHeaderField("Location")).toString();
                c.disconnect();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("HTTP " + code + " ao baixar " + info.url);
            }
            break;
        }
        MessageDigest md = sha256();
        long total = 0;
        int lastPct = -10;
        try (InputStream in = new BufferedInputStream(c.getInputStream()); OutputStream os = new FileOutputStream(part)) {
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) {
                total += r;
                if (total > info.size || total > MAX_SIZE) throw new IOException("arquivo maior que o esperado");
                os.write(buf, 0, r);
                md.update(buf, 0, r);
                int pct = (int) (total * 100 / info.size);
                if (pct >= lastPct + 10) {
                    log.line("  baixando... " + pct + "% (" + total / 1024 + " KB)");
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
            throw new IOException("o arquivo baixado nao confere com o SHA-256 esperado (recusado)");
        }
        if (!part.renameTo(dest)) throw new IOException("nao foi possivel salvar " + dest);
        log.line("Download conferido: SHA-256 " + got.substring(0, 16) + "...");
    }

    private RootfsInstaller() {}

    static File rootfs(File base) {
        return new File(base, "rootfs");
    }

    static boolean isInstalled(File base) {
        return new File(base, ".installed").exists() && new File(rootfs(base), "etc/os-release").exists();
    }

    static void install(Context ctx, File base, Log log) throws IOException {
        File root = rootfs(base);
        File marker = new File(base, ".installed");
        if (isInstalled(base)) return;
        Info info = readInfo(ctx);
        //noinspection ResultOfMethodCallIgnored
        base.mkdirs();
        File zip = new File(base, "shieldos.zip");
        if (!zip.exists()) {
            log.line("Primeira execucao: baixando o Shield OS do GitHub");
            log.line("  " + info.url);
            download(info, zip, log);
        }
        log.line("Instalando o Shield OS...");
        deleteTree(root);
        if (!root.mkdirs() && !root.isDirectory()) throw new IOException("nao foi possivel criar " + root);
        String rootCanon = root.getCanonicalPath();
        Map<String, String> hashes = new HashMap<>();
        int files = 0;
        byte[] buf = new byte[65536];
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                File out = new File(root, e.getName());
                String canon = out.getCanonicalPath();
                // protecao contra "zip slip": nada pode sair da raiz
                if (!canon.equals(rootCanon) && !canon.startsWith(rootCanon + File.separator)) {
                    throw new IOException("entrada invalida no zip: " + e.getName());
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
                files++;
            }
        }
        log.line("Extraidos " + files + " arquivos. Verificando integridade (SHA-256)...");
        File sums = new File(root, "boot/SHA256SUMS");
        int checked = 0;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(sums), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                int sp = line.indexOf("  ");
                if (sp != 64) continue;
                String want = line.substring(0, 64), path = line.substring(66);
                String got = hashes.get(path);
                if (!want.equals(got)) throw new IOException("arquivo corrompido: " + path);
                checked++;
            }
        }
        log.line("Integridade OK: " + checked + " arquivos conferidos.");
        try (OutputStream os = new FileOutputStream(marker)) {
            os.write(info.sha256.getBytes(StandardCharsets.UTF_8));
        }
        // o zip ja foi extraido e conferido: libera o espaco
        //noinspection ResultOfMethodCallIgnored
        zip.delete();
    }

    /** Copia um arquivo externo (ex.: um .spi) para /mnt/import dentro do sistema. */
    static String importFile(File base, String name, InputStream in) throws IOException {
        String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.isEmpty() || safe.startsWith(".")) safe = "arquivo" + safe;
        File dir = new File(rootfs(base), "mnt/import");
        dir.mkdirs();
        File out = new File(dir, safe);
        try (OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
        }
        return "/mnt/import/" + safe;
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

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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Instala o Shield OS pre-instalado (assets/shieldos.zip) na area privada do app
 * e confere o SHA-256 de cada arquivo contra /boot/SHA256SUMS.
 */
final class RootfsInstaller {
    interface Log {
        void line(String s);
    }

    private static final String ASSET = "shieldos.zip";
    private static final String VERSION = "1.0.0";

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
        log.line("Primeira execucao: instalando o Shield OS a partir de " + ASSET + " ...");
        deleteTree(root);
        if (!root.mkdirs() && !root.isDirectory()) throw new IOException("nao foi possivel criar " + root);
        String rootCanon = root.getCanonicalPath();
        Map<String, String> hashes = new HashMap<>();
        int files = 0;
        byte[] buf = new byte[65536];
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(ctx.getAssets().open(ASSET)))) {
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
            os.write(VERSION.getBytes(StandardCharsets.UTF_8));
        }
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

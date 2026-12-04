import org.eclipse.jdt.core.compiler.CategorizedProblem;
import org.eclipse.jdt.core.compiler.CharOperation;
import org.eclipse.jdt.internal.compiler.ClassFile;
import org.eclipse.jdt.internal.compiler.DefaultErrorHandlingPolicies;
import org.eclipse.jdt.internal.compiler.classfmt.ClassFileReader;
import org.eclipse.jdt.internal.compiler.classfmt.ClassFormatException;
import org.eclipse.jdt.internal.compiler.env.IBinaryMethod;
import org.eclipse.jdt.internal.compiler.env.ICompilationUnit;
import org.eclipse.jdt.internal.compiler.env.INameEnvironment;
import org.eclipse.jdt.internal.compiler.env.NameEnvironmentAnswer;
import org.eclipse.jdt.internal.compiler.impl.CompilerOptions;
import org.eclipse.jdt.internal.compiler.problem.DefaultProblemFactory;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * "shield build": turns a Java project into a Shield OS package, inside the phone.
 *
 * The Eclipse compiler creates the classes and Dex turns them into code for Android. Everything
 * happens in memory: this runs in an isolated process (see userland/devtool.cpp), without files.
 */
public final class Compiler {
    private static final List<String> PERMISSIONS = Arrays.asList("net", "location", "sensors", "vibrator", "files", "background");
    private static final List<String> SETTINGS = Arrays.asList("name", "version", "about", "icon", "color", "permissions", "main", "service");
    private static final String[] COLORS = {"blue", "3584E4", "teal", "2190A4", "green", "3A944A", "yellow", "C88800", "orange", "ED5B00", "red", "E62D42", "pink", "D56199", "purple", "9141AC", "gray", "6F8396"};
    private static final List<String> ICONS = Arrays.asList(("activity archive battery calculator camera check copy download edit file flash folder grid home info language "
            + "location lock media mic moon music net package palette play plus power repeat restart save search sensors settings shield shuffle speed sun terminal text "
            + "timer trash user users vibrator video").split(" "));
    /** What cannot work in an isolated process, and what to use instead. */
    private static final String[][] FORBIDDEN = {
            {"java/io/File java/io/FileInputStream java/io/FileOutputStream java/io/FileReader java/io/FileWriter java/io/RandomAccessFile java/nio/file/Files java/nio/file/Paths java/nio/file/Path", "shield.Files"},
            {"java/net/Socket java/net/ServerSocket java/net/DatagramSocket java/net/URLConnection java/net/HttpURLConnection javax/net/ssl/HttpsURLConnection", "shield.Net"},
            {"java/lang/ProcessBuilder java/lang/Process", ""}};
    private static final int MAX_PROGRAM = 4 * 1024 * 1024 - 1024;

    /** Files of the project that cannot become a program: the message is for the person. */
    private static final class Refused extends Exception {
        Refused(String why) { super(why); }
    }

    private static final class Problem {
        String file, what, fix;
        int line, from, to;  // position in the file
    }

    private final boolean en;
    private final String dir, user;
    private final Map<String, byte[]> files = new LinkedHashMap<>();
    private final Map<String, byte[]> library = new HashMap<>();
    private final Set<String> packages = new HashSet<>();
    private final Map<String, byte[]> classes = new LinkedHashMap<>();
    private final Map<String, String> origin = new HashMap<>();  // class -> source file
    private final Map<String, String> settings = new HashMap<>();
    private final Map<Integer, String[]> texts = new HashMap<>();
    private final List<Problem> problems = new ArrayList<>();

    private Compiler(boolean en, String user, String dir) {
        this.en = en;
        this.user = user;
        this.dir = dir;
    }

    private String m(String pt, String english) { return en ? english : pt; }

    private static byte[] utf(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    private static String text(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        return o.toByteArray();
    }

    // ---------- library: Java and shield.* ----------

    private void load() throws IOException {
        try (ZipInputStream z = new ZipInputStream(Compiler.class.getResourceAsStream("/lib.zip"))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (!e.getName().endsWith(".class")) continue;
                String n = e.getName().substring(0, e.getName().length() - 6);
                library.put(n, all(z));
                pack(n);
            }
        }
        BufferedReader r = new BufferedReader(new InputStreamReader(Compiler.class.getResourceAsStream("/errors.txt"), StandardCharsets.UTF_8));
        for (String l; (l = r.readLine()) != null; ) {
            String[] f = l.split("\\|", -1);
            if (f.length == 4 && !l.startsWith("#")) texts.put(Integer.parseInt(f[0]), f);
        }
    }

    private void pack(String type) {
        for (int i = type.lastIndexOf('/'); i > 0; i = type.lastIndexOf('/', i - 1)) packages.add(type.substring(0, i));
    }

    private final class Names implements INameEnvironment {
        private NameEnvironmentAnswer find(String n) {
            byte[] d = library.get(n);
            try {
                return d == null ? null : new NameEnvironmentAnswer(new ClassFileReader(d, (n + ".class").toCharArray(), true), null);
            } catch (ClassFormatException e) {
                return null;
            }
        }

        private String join(char[][] p, char[] n) { return p == null || p.length == 0 ? new String(n) : new String(CharOperation.concatWith(p, '/')) + "/" + new String(n); }

        @Override public NameEnvironmentAnswer findType(char[][] c) { return find(new String(CharOperation.concatWith(c, '/'))); }
        @Override public NameEnvironmentAnswer findType(char[] t, char[][] p) { return find(join(p, t)); }
        @Override public boolean isPackage(char[][] p, char[] n) { return packages.contains(join(p, n)); }
        @Override public void cleanup() {}
    }

    private static final class Source implements ICompilationUnit {
        final String file;
        final char[] text;

        Source(String file, String text) {
            this.file = file;
            this.text = text.toCharArray();
        }

        @Override public char[] getContents() { return text; }
        @Override public char[] getMainTypeName() { return file.substring(file.lastIndexOf('/') + 1, file.length() - 5).toCharArray(); }
        @Override public char[][] getPackageName() { return null; }
        @Override public char[] getFileName() { return file.toCharArray(); }
    }

    // ---------- compiling ----------

    private void compile() throws Refused {
        List<Source> units = new ArrayList<>();
        for (String f : files.keySet()) if (f.endsWith(".java")) units.add(new Source(f, text(files.get(f))));
        if (units.isEmpty()) throw new Refused(m("Não há código Java em ", "There is no Java code in ") + (dir.equals(".") ? "" : dir + "/") + "src. "
                + m("Crie um projeto com: shield new meu-app", "Create a project with: shield new my-app"));
        Map<String, String> o = new HashMap<>();
        for (String k : new String[] {CompilerOptions.OPTION_Source, CompilerOptions.OPTION_Compliance, CompilerOptions.OPTION_TargetPlatform}) o.put(k, "16");
        o.put(CompilerOptions.OPTION_LineNumberAttribute, CompilerOptions.GENERATE);
        o.put(CompilerOptions.OPTION_SourceFileAttribute, CompilerOptions.GENERATE);
        o.put(CompilerOptions.OPTION_LocalVariableAttribute, CompilerOptions.DO_NOT_GENERATE);
        new org.eclipse.jdt.internal.compiler.Compiler(new Names(), DefaultErrorHandlingPolicies.proceedWithAllProblems(), new CompilerOptions(o), r -> {
            CategorizedProblem[] errors = r.getErrors();
            if (errors != null) for (CategorizedProblem p : errors) {
                String[] t = texts.get(p.getID() & 0x1FFFFF);
                problem(new String(r.getFileName()), p.getSourceLineNumber(), p.getSourceStart(), p.getSourceEnd(),
                        en || t == null ? p.getMessage() : simple(t, fill(t[1], p.getArguments())), t == null ? "" : fill(t[en ? 3 : 2], p.getArguments()));
            }
            for (ClassFile f : r.getClassFiles()) {
                String n = new String(CharOperation.concatWith(f.getCompoundName(), '/'));
                classes.put(n, f.getBytes());
                origin.put(n, new String(r.getFileName()));
            }
        }, new DefaultProblemFactory(Locale.ENGLISH)).compile(units.toArray(new ICompilationUnit[0]));
        if (problems.isEmpty()) for (String n : new ArrayList<>(classes.keySet())) classes.put(n, check(n, classes.get(n)));
    }

    /** "java.lang.String" is only "String" for the person, except in an import. */
    private static String simple(String[] t, String s) { return t[0].equals("390") ? s : s.replaceAll("\\b(?:[a-z_][a-z_0-9]*\\.)+(?=[A-Z])", ""); }

    private static String fill(String s, String[] args) {
        for (int i = 0; args != null && i < args.length; i++) s = s.replace("{" + i + "}", String.valueOf(args[i]));
        return s;
    }

    private void problem(String file, int line, int from, int to, String what, String fix) {
        for (Problem p : problems) if (p.file.equals(file) && p.line == line) return;  // the others usually come from the first
        Problem p = new Problem();
        p.file = file;
        p.line = line;
        p.from = from;
        p.to = to;
        p.what = what;
        p.fix = fix;
        problems.add(p);
    }

    /** Refuses classes that cannot work here, and makes System.exit tell the status to the kernel. */
    private byte[] check(String name, byte[] code) {
        ByteBuffer b = ByteBuffer.wrap(code);
        int n = b.getShort(8) & 0xffff, at = 10;
        int[] pos = new int[n];
        for (int i = 1; i < n; i++) {
            pos[i] = at;
            switch (code[at]) {
                case 1: at += 3 + (b.getShort(at + 1) & 0xffff); break;
                case 5: case 6: at += 9; i++; break;
                case 7: case 8: case 16: case 19: case 20: at += 3; break;
                case 15: at += 4; break;
                default: at += 5;
            }
        }
        int system = 0, fixed = 0;
        for (int i = 1; i < n; i++) {
            if (pos[i] == 0 || code[pos[i]] != 7) continue;
            String c = constant(b, pos, b.getShort(pos[i] + 1) & 0xffff);
            if (c.equals("java/lang/System")) system = i;
            for (String[] f : FORBIDDEN) {
                if (!Arrays.asList(f[0].split(" ")).contains(c)) continue;
                String file = origin.get(name), simple = c.substring(c.lastIndexOf('/') + 1), src = text(files.get(file));
                Matcher w = Pattern.compile("(?m)^(?!\\s*import ).*?\\b(" + simple + ")\\b").matcher(src);
                boolean found = w.find();
                int from = found ? w.start(1) : 0;
                problem(file, 1 + (int) src.substring(0, from).chars().filter(x -> x == '\n').count(), from, from + simple.length() - 1,
                        m("\"" + simple + "\" não funciona aqui, porque os programas rodam isolados", "\"" + simple + "\" does not work here, because programs run isolated"),
                        f[1].isEmpty() ? "" : m("Use " + f[1] + ". Veja: man java", "Use " + f[1] + ". See: man java"));
            }
        }
        if (system == 0) return code;
        byte[] out = Arrays.copyOf(code, code.length);
        for (int i = 1; i < n; i++) {
            if (pos[i] == 0 || code[pos[i]] != 10 || (b.getShort(pos[i] + 1) & 0xffff) != system) continue;
            int nt = pos[b.getShort(pos[i] + 3) & 0xffff];
            if (!constant(b, pos, b.getShort(nt + 1) & 0xffff).equals("exit")) continue;
            out[pos[i] + 1] = (byte) ((n + 1) >> 8);
            out[pos[i] + 2] = (byte) (n + 1);
            fixed++;
        }
        if (fixed == 0) return code;
        byte[] to = utf("shield/Start");  // two more constants: its name and the class
        ByteBuffer r = ByteBuffer.allocate(code.length + to.length + 6);
        r.put(out, 0, at).put((byte) 1).putShort((short) to.length).put(to).put((byte) 7).putShort((short) n).put(out, at, code.length - at);
        r.putShort(8, (short) (n + 2));
        return r.array();
    }

    private static String constant(ByteBuffer b, int[] pos, int i) { return new String(b.array(), pos[i] + 3, b.getShort(pos[i] + 1) & 0xffff, StandardCharsets.UTF_8); }

    // ---------- what kind of program it is ----------

    private ClassFileReader read(String n) {
        byte[] d = classes.containsKey(n) ? classes.get(n) : library.get(n);
        try {
            return d == null ? null : new ClassFileReader(d, n.toCharArray());
        } catch (ClassFormatException e) {
            return null;
        }
    }

    private boolean window(String n) {
        for (ClassFileReader c = read(n); c != null && c.getSuperclassName() != null; c = read(new String(c.getSuperclassName())))
            if (new String(c.getSuperclassName()).equals("shield/App")) return (read(n).getModifiers() & 0x400) == 0;  // not abstract
        return false;
    }

    private boolean command(String n) {
        ClassFileReader c = read(n);
        IBinaryMethod[] l = c == null ? null : c.getMethods();
        if (l != null) for (IBinaryMethod x : l)
            if (new String(x.getSelector()).equals("main") && new String(x.getMethodDescriptor()).equals("([Ljava/lang/String;)V") && (x.getModifiers() & 8) != 0) return true;
        return false;
    }

    private String main() throws Refused {
        String want = settings.getOrDefault("main", "").replace('.', '/'), service = settings.getOrDefault("service", "").replace('.', '/');
        if (!want.isEmpty()) {
            if (window(want) || command(want)) return want;
            throw new Refused(m("shield.txt: a classe de \"main\" não existe ou não tem o que abrir: ", "shield.txt: the class in \"main\" does not exist or has nothing to open: ") + want);
        }
        List<String> l = new ArrayList<>();
        for (String n : classes.keySet()) if ((window(n) || command(n)) && !n.equals(service)) l.add(n);
        if (l.contains("Main")) return "Main";
        if (l.size() == 1) return l.get(0);
        if (l.isEmpty() && !service.isEmpty()) return service;
        throw new Refused(l.isEmpty() ? m("Falta por onde começar. Crie uma classe que \"extends App\" (aplicativo) ou com \"public static void main(String[] args)\" (comando).",
                "There is nowhere to start. Create a class that \"extends App\" (app) or has \"public static void main(String[] args)\" (command).")
                : m("Há mais de uma classe para abrir: ", "There is more than one class to open: ") + String.join(", ", l) + m(". Escolha no shield.txt: main=", ". Choose in shield.txt: main=") + l.get(0));
    }

    // ---------- settings ----------

    private void settings() throws Refused {
        byte[] f = files.get("shield.txt");
        String name = dir.substring(dir.lastIndexOf('/') + 1);
        settings.put("name", name.equals(".") || name.isEmpty() ? "Main" : name);
        int at = 0;
        for (String l : f == null ? new String[0] : text(f).split("\r?\n")) {
            at++;
            if (l.trim().isEmpty() || l.startsWith("#")) continue;
            int eq = l.indexOf('=');
            String k = eq < 0 ? l.trim() : l.substring(0, eq).trim();
            if (eq < 0 || !SETTINGS.contains(k)) throw bad(at, "\"" + k + "\" " + m("não existe. Pode usar: ", "does not exist. You can use: ") + String.join(", ", SETTINGS));
            String v = l.substring(eq + 1).trim();
            if (v.isEmpty()) continue;
            if (k.equals("permissions")) {
                for (String p : v.split("[, ]+")) if (!PERMISSIONS.contains(p)) throw bad(at, "\"" + p + "\" " + m("não é uma permissão. Existem: ", "is not a permission. They are: ") + String.join(", ", PERMISSIONS));
                v = String.join(",", v.split("[, ]+"));
            }
            if (k.equals("icon") && !ICONS.contains(v)) throw bad(at, "\"" + v + "\" " + m("não é um ícone. Existem: ", "is not an icon. They are: ") + String.join(", ", ICONS));
            if (k.equals("version") && !v.matches("[0-9]+(\\.[0-9]+)*")) throw bad(at, m("a versão é feita de números, como 1.0", "the version is made of numbers, such as 1.0"));
            if (k.equals("color")) {
                int i = Arrays.asList(COLORS).indexOf(v);
                v = i >= 0 ? COLORS[i + 1] : v.replace("#", "");
                if (!v.matches("[0-9A-Fa-f]{6}")) throw bad(at, m("cor desconhecida. Use blue, teal, green, yellow, orange, red, pink, purple, gray ou um código como #3584E4",
                        "unknown color. Use blue, teal, green, yellow, orange, red, pink, purple, gray or a code such as #3584E4"));
            }
            settings.put(k, v);
        }
        if (id().isEmpty()) throw new Refused(m("O nome do programa precisa ter letras ou números.", "The name of the program needs letters or numbers."));
    }

    private Refused bad(int line, String why) { return new Refused("shield.txt, " + m("linha ", "line ") + line + ": " + why); }

    private String id() { return Normalizer.normalize(settings.get("name"), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", ""); }

    // ---------- result ----------

    private String report() {
        StringBuilder o = new StringBuilder();
        problems.sort((a, b) -> a.file.equals(b.file) ? a.line - b.line : a.file.compareTo(b.file));
        for (Problem p : problems) {
            String src = text(files.get(p.file));
            int begin = src.lastIndexOf('\n', Math.max(0, Math.min(p.from, src.length()) - 1)) + 1, end = src.indexOf('\n', begin);
            if (p.from == 0) begin = 0;
            String line = src.substring(begin, end < 0 ? src.length() : end).replace("\r", "");
            int col = Math.max(0, Math.min(p.from - begin, line.length())), len = Math.max(1, Math.min(p.to - p.from + 1, line.length() - col)), cut = 0;
            while (cut < line.length() && cut < col && (line.charAt(cut) == ' ' || line.charAt(cut) == '\t')) cut++;  // no need for the indentation
            String n = String.valueOf(p.line);
            o.append("\033[1;31m").append(m("Erro em ", "Error in ")).append(p.file).append(m(", linha ", ", line ")).append(n).append(m(", coluna ", ", column ")).append(col + 1).append("\033[0m\n\n");
            o.append("  ").append(n).append(" | ").append(line.substring(cut).replace('\t', ' ')).append('\n');
            o.append("  ").append(spaces(n.length())).append(" | ").append(spaces(col - cut)).append("\033[31m");
            for (int i = 0; i < len; i++) o.append('^');
            o.append("\033[0m\n\n").append(en ? p.what : p.what.substring(0, 1).toUpperCase(Locale.ROOT) + p.what.substring(1)).append(p.what.endsWith(".") ? "\n" : ".\n");
            if (!p.fix.isEmpty()) o.append(m("Como resolver: ", "How to fix: ")).append(p.fix).append('\n');
            o.append('\n');
        }
        return o.append(problems.size()).append(problems.size() == 1 ? m(" erro", " error") : m(" erros", " errors")).append('\n').toString();
    }

    private static String spaces(int n) {
        char[] c = new char[Math.max(0, n)];
        Arrays.fill(c, ' ');
        return new String(c);
    }

    private static void put(ByteArrayOutputStream o, byte[]... all) {
        for (byte[] b : all) {
            for (int i = 0; i < 4; i++) o.write(b.length >> (8 * i));
            o.write(b, 0, b.length);
        }
    }

    private static byte[] zip(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(o)) {
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                ZipEntry x = new ZipEntry(e.getKey());
                x.setTime(315550800000L);  // the same project always gives the same file
                z.putNextEntry(x);
                z.write(e.getValue());
            }
        }
        return o.toByteArray();
    }

    private byte[] code() throws Exception {
        Map<String, byte[]> all = new TreeMap<>(classes);
        for (Map.Entry<String, byte[]> e : library.entrySet()) if (e.getKey().startsWith("shield/")) all.put(e.getKey(), e.getValue());
        if (System.getProperty("java.vm.name", "").equals("Dalvik")) return Dex.convert(all, library);
        Map<String, byte[]> jar = new LinkedHashMap<>();  // tests on a computer
        for (Map.Entry<String, byte[]> e : all.entrySet()) jar.put(e.getKey() + ".class", e.getValue());
        return zip(jar);
    }

    private byte[] build() throws Exception {
        load();
        settings();
        compile();
        if (!problems.isEmpty()) return answer(1, report());
        String main = main(), id = id(), title = settings.get("name"), version = settings.getOrDefault("version", "1.0"), permissions = settings.getOrDefault("permissions", "");
        String service = settings.getOrDefault("service", "");
        boolean window = window(main);
        if (!service.isEmpty()) {
            if (!command(service.replace('.', '/'))) throw new Refused(m("shield.txt: a classe de \"service\" precisa ter \"public static void main(String[] args)\": ", "shield.txt: the class in \"service\" needs \"public static void main(String[] args)\": ") + service);
            if (!Arrays.asList(permissions.split(",")).contains("background")) permissions += permissions.isEmpty() ? "background" : ",background";
        }
        Map<String, byte[]> assets = new TreeMap<>();
        for (Map.Entry<String, byte[]> e : files.entrySet()) if (e.getKey().startsWith("assets/")) assets.put(e.getKey().substring(7), e.getValue());
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(utf("#!native javavm\n"));
        put(p, utf("main=" + main.replace('/', '.') + "\nkind=" + (window ? "window" : "command") + "\nname=" + title + "\npermissions=" + permissions + "\nservice=" + service + "\n"), code(), zip(assets));
        byte[] program = p.toByteArray();
        if (program.length > MAX_PROGRAM) throw new Refused(m("O programa passou de 4 MB. Diminua os arquivos da pasta assets.", "The program is bigger than 4 MB. Make the files in the assets folder smaller."));

        String to = dir.equals(".") ? "build/" : dir + "/build/", in = to + "package/root/usr/";
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        put(o, utf("0"), utf(m("Compilado: ", "Compiled: ") + title + " " + version + "\n"));
        put(o, utf(to + "run"), utf("x"), program);
        put(o, utf(to + "id"), utf("-"), utf("app-" + id + "\n"));
        put(o, utf(to + "kind"), utf("-"), utf(window ? "window\n" : "command\n"));
        put(o, utf(to + "package/manifest"), utf("-"), utf("name=app-" + id + "\nversion=" + version + "\ntitle=" + title + "\nauthor=" + user + "\ndescription=" + settings.getOrDefault("about", title)
                + "\npermissions=" + permissions + "\n"));
        put(o, utf(in + (window ? "lib/apps/" + id + ".run" : "bin/" + id)), utf("x"), program);
        if (window || !service.isEmpty()) put(o, utf(in + "share/applications/" + id + ".app"), utf("-"), utf("name=" + title + "\nicon=" + settings.getOrDefault("icon", "package") + "\ncolor="
                + settings.getOrDefault("color", COLORS[1]) + "\ntype=program\norder=50\n" + (service.isEmpty() ? "" : "service=yes\n") + (window ? "" : "hidden=yes\n")));
        return o.toByteArray();
    }

    // ---------- requests from userland/devtool.cpp ----------

    private static byte[] chunk(DataInputStream in) throws IOException {
        byte[] b = new byte[Integer.reverseBytes(in.readInt())];
        in.readFully(b);
        return b;
    }

    private static byte[] answer(int status, String text) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        put(o, utf(String.valueOf(status)), utf(text));
        return o.toByteArray();
    }

    /** Request: language, user, arguments (build, folder) and project files. Answer: status, message and files to write. */
    private static byte[] work(byte[] request) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(request));
        boolean en = text(chunk(in)).equals("en");
        String user = text(chunk(in));
        String[] args = new String[Integer.parseInt(text(chunk(in)))];
        for (int i = 0; i < args.length; i++) args[i] = text(chunk(in));
        if (args.length != 2 || !args[0].equals("build")) return answer(2, en ? "usage: shield build [project]\n" : "uso: shield build [projeto]\n");
        String dir = args[1].replaceAll("(?<=.)/+$", "");
        Compiler c = new Compiler(en, user, dir);
        while (in.available() > 0) {
            String p = text(chunk(in));
            byte[] d = chunk(in);
            String n = p.startsWith(args[1]) && !args[1].equals(".") ? p.substring(args[1].length()).replaceAll("^/+", "") : p;
            if (n.endsWith(".java") ? n.startsWith("src/") || !n.contains("/") : n.equals("shield.txt") || n.startsWith("assets/")) c.files.put(n, d);
        }
        try {
            return c.build();
        } catch (Refused e) {
            return answer(1, e.getMessage() + "\n");
        } catch (Throwable e) {
            return answer(1, (en ? "The compiler failed: " : "O compilador falhou: ") + e + "\n");
        }
    }

    public static void main(InputStream in, OutputStream out) throws IOException {
        out.write(work(chunk((DataInputStream) in)));
        out.flush();
    }
}

package shield;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Where every program starts. The system calls it; programs do not need to. */
public final class Start {
    static boolean english;
    static String name, user, home, folder;

    private Start() {}

    private static String take(DataInputStream in) throws IOException {
        byte[] b = new byte[Integer.reverseBytes(in.readInt())];
        in.readFully(b);
        return Link.text(b);
    }

    public static void main(InputStream channel, OutputStream out) throws Exception {
        DataInputStream in = (DataInputStream) channel;
        String main = take(in);
        name = take(in);
        english = take(in).equals("en");
        user = take(in);
        home = take(in);
        folder = take(in);
        boolean window = take(in).equals("1");
        String[] args = new String[Integer.parseInt(take(in))];
        for (int i = 0; i < args.length; i++) args[i] = take(in);
        Link.open(in, out);
        System.setIn(new Link.In());
        System.setOut(new PrintStream(new java.io.BufferedOutputStream(new Link.Out("1"), 8192), true, "UTF-8"));
        System.setErr(new PrintStream(new java.io.BufferedOutputStream(new Link.Out("2"), 8192), true, "UTF-8"));
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag(english ? "en-US" : "pt-BR"));

        int[] status = {0};
        ThreadGroup group = new ThreadGroup("program") {
            @Override
            public void uncaughtException(Thread t, Throwable e) { e.printStackTrace(); }
        };
        Thread t = new Thread(group, () -> {
            try {
                run(Class.forName(main, true, Start.class.getClassLoader()), window, args);
            } catch (Throwable e) {
                status[0] = 1;
                Throwable why = e instanceof InvocationTargetException ? e.getCause() : e;
                if (window) App.failed(why);
                why.printStackTrace();
            }
        }, "main", 8 << 20);
        t.start();
        t.join();
        // like in any Java program, the other threads finish their work first
        Thread[] left = new Thread[64];
        for (boolean more = !window; more; ) {
            more = false;
            int n = group.enumerate(left);
            for (int i = 0; i < n; i++) {
                if (left[i].isDaemon() || left[i] == t) continue;
                left[i].join();
                more = true;
            }
        }
        exit(status[0]);
    }

    /** Ends the program. System.exit also comes here. */
    public static void exit(int status) {
        try {
            System.out.flush();
            System.err.flush();
            Link.ask(Link.EXIT, String.valueOf(status));  // the kernel ends this process
        } catch (ShieldException e) {
            Runtime.getRuntime().halt(status);
        }
    }

    private static void run(Class<?> c, boolean window, String[] args) throws Exception {
        if (window) {
            java.lang.reflect.Constructor<?> k = c.getDeclaredConstructor();
            k.setAccessible(true);
            ((App) k.newInstance()).loop();
            return;
        }
        Method m = c.getDeclaredMethod("main", String[].class);
        m.setAccessible(true);
        if (!Modifier.isStatic(m.getModifiers())) throw new NoSuchMethodException("static main");
        m.invoke(null, (Object) args);
    }
}

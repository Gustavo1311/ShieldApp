package shield;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * An app with a window. The screen is drawn again by itself after every tap, letter or timer,
 * so "draw" only has to say how it looks now.
 */
public abstract class App {
    private static final class Timer {
        long at;
        int every;
        Action what;
    }

    private final Deque<Page> pages = new ArrayDeque<>();
    private final List<Timer> timers = new ArrayList<>();
    private final Deque<Screen> drawn = new ArrayDeque<>();  // a tap may refer to a screen that was just replaced
    private final Deque<Action> todo = new ArrayDeque<>();
    private String notice = "", ack = "0";
    private static String last = "0";
    private boolean away;
    private int frames;

    /** What the first screen shows. */
    protected abstract void draw(Screen s) throws Exception;

    /** Called once, before the first screen. */
    protected void start() throws Exception {}

    /** Opens another screen over this one. */
    public final void open(Page p) { pages.push(p); }

    /** Goes back to the previous screen. */
    public final void back() {
        if (!pages.isEmpty()) pages.pop();
    }

    /** Shows a short message. */
    public final void message(String text) { notice = text; }

    /** Repeats while the app is on the screen. 1000 is one second. */
    public final void every(int milliseconds, Action what) { timer(milliseconds, milliseconds, what); }

    /** Does it once, later. */
    public final void after(int milliseconds, Action what) { timer(milliseconds, 0, what); }

    private void timer(int in, int every, Action what) {
        Timer t = new Timer();
        t.at = now() + in;
        t.every = every;
        t.what = what;
        synchronized (timers) {
            timers.add(t);
        }
    }

    /** Lets other threads change what the screen shows. */
    public final void run(Action what) {
        synchronized (todo) {
            todo.add(what);
        }
        Link.events.add("");
    }

    /** Slow work, such as the internet, without freezing the screen. Use run() to show the result. */
    public final void background(Action what) {
        Thread t = new Thread(() -> {
            try {
                what.run();
            } catch (Throwable e) {
                run(() -> { throw e instanceof Exception ? (Exception) e : new RuntimeException(e); });
            }
        }, "background");
        t.setDaemon(true);
        t.start();
    }

    private static long now() { return System.nanoTime() / 1000000; }

    final void loop() throws Exception {
        start();
        show();
        for (;;) {
            long wait = 60000, now = now();
            synchronized (timers) {
                if (!away) for (Timer t : timers) wait = Math.min(wait, Math.max(0, t.at - now));
            }
            String e = Link.events.poll(wait, TimeUnit.MILLISECONDS);
            boolean changed = false;
            for (; e != null; e = Link.events.poll()) changed |= e.isEmpty() || event(e.split("\0", -1));
            for (Action a; ; a.run()) {
                synchronized (todo) {
                    a = todo.poll();
                }
                if (a == null) break;
                changed = true;
            }
            List<Timer> due = new ArrayList<>();
            now = now();
            synchronized (timers) {
                if (!away) for (Timer t : timers) if (t.at <= now) due.add(t);
                for (Timer t : due) {
                    if (t.every == 0) timers.remove(t);
                    else t.at = now + Math.max(10, t.every);
                }
            }
            for (Timer t : due) t.what.run();
            if (changed || !due.isEmpty()) show();
        }
    }

    /** number of the event, what happened, "screen:element" and value */
    private boolean event(String[] f) throws Exception {
        if (f.length < 4) return false;
        ack = last = f[0];
        if (f[1].equals("pause")) away = true;
        else if (f[1].equals("resume")) away = false;
        else if (f[1].equals("back")) back();
        else {
            int colon = f[2].indexOf(':'), id = Integer.parseInt(f[2].substring(colon + 1)), at = Integer.parseInt(f[2].substring(0, colon));
            for (Screen s : drawn) if (s.number == at && id >= 0 && id < s.actions.size()) s.actions.get(id).set(f[3]);
        }
        return !f[1].equals("pause");
    }

    private void show() throws Exception {
        Screen s = new Screen(++frames, Start.name);
        if (pages.isEmpty()) draw(s);
        else pages.peek().draw(s);
        drawn.addFirst(s);
        if (drawn.size() > 30) drawn.removeLast();
        Link.ask(Link.FRAME, field(ack) + field(s.title) + field(String.valueOf(pages.size() + 1)) + field(notice) + s.out);
        notice = "";
    }

    static String field(String s) { return s.replace('\0', ' ') + '\0'; }

    /** Last screen: says why the program stopped, and where. */
    static void failed(Throwable e) {
        String where = "";
        for (Throwable x = e; x != null && where.isEmpty(); x = x.getCause())
            for (StackTraceElement t : x.getStackTrace()) {
                String c = t.getClassName();
                if (c.startsWith("shield.") || c.startsWith("java.") || c.startsWith("jdk.") || c.startsWith("sun.") || c.startsWith("dalvik.") || c.startsWith("libcore.") || t.getLineNumber() <= 0) continue;
                where = t.getFileName() + (Start.english ? ", line " : ", linha ") + t.getLineNumber() + ": ";
                break;
            }
        String what = e instanceof ShieldException ? e.getMessage() : e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        Link.ask(Link.FRAME, field(last) + field(Start.name) + field("1") + field("") + field("error") + field("-1") + field(where + what) + field(""));
    }
}

package com.shield.app.ui;

import android.view.MotionEvent;
import android.view.View;

/**
 * Parts of the system that come in packages and are updated by spi: the home screen (shield-ui),
 * the lock screen (shield-security) and the gestures (shield-touchscreen). The kernel only hands over
 * their code if it is signed with the key of the APK. When one is missing or breaks, the Shell uses the
 * simple version kept in the APK (safe mode).
 */
public final class Modules {
    private Modules() {}

    /** What the home screen shows. */
    public static final int HOME = 0, APPS = 1, WINDOWS = 2;

    /** Packages of each part, in the order they are loaded. */
    public static final String SECURITY = "shield-security", TOUCH = "shield-touchscreen", UI = "shield-ui";

    /** Home screen, app menu and open windows. Built with new X(Shell). */
    public interface Home {
        View view();
        int mode();
        void show(int mode);
        /** The list of apps or the windows changed. */
        void rebuild();
        /** Once a minute. */
        void tick();
        /** Someone logged in: reads the bar and the home screen of the person. */
        void loggedIn();
    }

    /** Lock screen of one account. */
    public interface Lock {
        View view();
        void tick();
        /** Android Back button. */
        void back();
    }

    /** Creates the lock screens. Built with new X(Shell). Passwords are always checked by the kernel. */
    public interface Security {
        Lock lock(String user);
    }

    /** Touches on the line at the bottom and on the top bar. Built with new X(Shell). */
    public interface Touch {
        boolean handle(View v, MotionEvent e);
        boolean bar(View v, MotionEvent e);
    }
}

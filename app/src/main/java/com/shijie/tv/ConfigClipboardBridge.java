package com.shijie.tv;

public final class ConfigClipboardBridge {
    public interface Listener {
        void onText(String text);
    }

    private static Listener listener;
    private static String pendingText;

    private ConfigClipboardBridge() {}

    public static void attach(Listener nextListener) {
        String buffered;
        synchronized (ConfigClipboardBridge.class) {
            listener = nextListener;
            buffered = pendingText;
            pendingText = null;
        }
        if (buffered != null) nextListener.onText(buffered);
    }

    public static synchronized void detach(Listener currentListener) {
        if (listener == currentListener) listener = null;
    }

    public static void submit(String text) {
        Listener current;
        synchronized (ConfigClipboardBridge.class) {
            current = listener;
            if (current == null) {
                pendingText = text;
                return;
            }
        }
        current.onText(text);
    }

    static synchronized void resetForTests() {
        listener = null;
        pendingText = null;
    }
}

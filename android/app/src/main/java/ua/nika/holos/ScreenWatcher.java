package ua.nika.holos;

import android.accessibilityservice.AccessibilityService;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Версія 9: «Голос Ніки: підготовка екрана». Як Перекладач, бачить увесь екран і одразу віддає всі тексти на ньому
 * голосу, щоб той приготував їх наперед (спершу біля фокуса, потім решту). Нічого не озвучує і не змінює дотики,
 * тому не заважає Ніці. Працює лише тоді, коли «Голос Ніки» вибрано синтезатором і голос завантажено.
 */
public class ScreenWatcher extends AccessibilityService {
    private HandlerThread thread;
    private Handler handler;
    private final Runnable scan = this::scan;
    private String lastSig = "";
    static volatile int screens = 0;

    @Override
    protected void onServiceConnected() {
        thread = new HandlerThread("holos-screen");
        thread.start();
        handler = new Handler(thread.getLooper());
        Journal.add(this, "підготовка екрана увімкнена");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || handler == null) return;
        int t = e.getEventType();
        long delay;
        if (t == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) delay = 150;
        else if (t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) delay = 300;
        else delay = 700; // зміни вмісту і прокрутка: дочекатися, поки екран заспокоїться
        handler.removeCallbacks(scan);
        handler.postDelayed(scan, delay);
    }

    private boolean active() {
        try {
            String synth = Settings.Secure.getString(getContentResolver(), "tts_default_synth");
            return getPackageName().equals(synth) && (PiperVoices.on(this) || Engine.haveModel(this));
        } catch (Exception e) {
            return false;
        }
    }

    private void scan() {
        if (!active()) return;
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return;
            List<AccessibilityNodeInfo> nodes = new ArrayList<>();
            collect(root, nodes, 0);
            AccessibilityNodeInfo focus = findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
            int idx = -1;
            if (focus != null) {
                for (int i = 0; i < nodes.size(); i++) {
                    if (nodes.get(i).equals(focus)) { idx = i; break; }
                }
            }
            List<Integer> order = new ArrayList<>();
            if (idx >= 0) {
                for (int k = 1; k <= 10; k++) if (idx + k < nodes.size()) order.add(idx + k);
                for (int k = 1; k <= 3; k++) if (idx - k >= 0) order.add(idx - k);
            }
            for (int i = 0; i < nodes.size(); i++) if (!order.contains(i) && i != idx) order.add(i);
            List<String> texts = new ArrayList<>();
            for (int i : order) {
                String l = label(nodes.get(i));
                if (!l.isEmpty() && !texts.contains(l)) texts.add(l);
            }
            if (texts.isEmpty()) return;
            String sig = String.join("|", texts);
            if (sig.equals(lastSig)) return;
            lastSig = sig;
            screens++;
            Prefetch.submit(this, texts, true);
        } catch (RuntimeException e) {
            // Вікно змінилося під час читання: наступна подія прочитає знову.
        }
    }

    private static void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 40 || out.size() >= 250) return;
        if (!n.isVisibleToUser()) return;
        if (!label(n).isEmpty()) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), out, depth + 1);
    }

    private static String label(AccessibilityNodeInfo n) {
        CharSequence cs = n.getContentDescription();
        if (cs == null || cs.toString().trim().isEmpty()) cs = n.getText();
        if (cs == null) return "";
        String t = cs.toString().trim();
        return t.length() > 300 ? t.substring(0, 300) : t;
    }

    @Override
    public void onInterrupt() { }

    @Override
    public void onDestroy() {
        if (thread != null) thread.quitSafely();
        super.onDestroy();
    }
}

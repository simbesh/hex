package ly.anoma.hex.typing;

import android.app.Instrumentation;
import android.os.Bundle;
import java.io.FileInputStream;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

/** Standalone test package: no activities, IME selection, microphone or existing app data. */
public final class IpcCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle report = new Bundle();
        GboardClient client = null;
        try {
            String apk = getTargetContext().getPackageManager()
                .getApplicationInfo("com.google.android.inputmethod.latin", 0).sourceDir;
            try (FileInputStream input = new FileInputStream(apk)) {
                GboardModelFile.INSTANCE.install(input, new java.io.File(getTargetContext().getNoBackupFilesDir(), "gboard/" + GboardModelFile.VERSION));
            }
            AtomicBoolean failed = new AtomicBoolean();
            client = new GboardClient(getTargetContext(), () -> { failed.set(true); return kotlin.Unit.INSTANCE; });
            long deadline = System.nanoTime() + 5_000_000_000L;
            TypingBackend.Result result;
            do {
                Thread.sleep(30);
                result = client.words("thank you so ", "", Collections.emptyList(), null, false);
            } while (result.getWords().isEmpty() && !failed.get() && System.nanoTime() < deadline);
            if (result.getWords().isEmpty() || !result.getWords().get(0).equals("much"))
                throw new AssertionError("IPC predictions: " + result);
            checkSwipePreviews(client);
            client.close();
            if (!client.words("thank you so ", "", Collections.emptyList(), null, false).getWords().isEmpty())
                throw new AssertionError("Closed engine still receives text");
            client = new GboardClient(getTargetContext(), () -> { failed.set(true); return kotlin.Unit.INSTANCE; });
            deadline = System.nanoTime() + 5_000_000_000L;
            do {
                Thread.sleep(30);
                result = client.words("it is so ", "", Collections.emptyList(), null, false);
            } while (result.getWords().isEmpty() && System.nanoTime() < deadline);
            if (result.getWords().isEmpty() || !result.getWords().get(0).equals("nice"))
                throw new AssertionError("Reopened engine: " + result);
            client.close(); client = null;
            report.putString("result", "PASS: installed APK import, private decoder service IPC, repeated swipe previews at two densities, engine shutdown and reopening");
            finish(-1, report);
        } catch (Throwable failure) {
            report.putString("result", "FAIL: " + failure);
            finish(0, report);
        } finally { if (client != null) client.close(); }
    }
    private static void checkSwipePreviews(GboardClient client) {
        KeyGrid base = GboardNative.Companion.getDefaultGrid();
        for (double scale : new double[]{1.0, 3.0}) {
            java.util.Map<Character, KeyPoint> centres = new java.util.LinkedHashMap<>();
            for (java.util.Map.Entry<Character, KeyPoint> key : base.getCentres().entrySet())
                centres.put(key.getKey(), new KeyPoint(key.getValue().getX() * scale, key.getValue().getY() * scale));
            KeyGrid grid = new KeyGrid(centres, 40 * scale, 56 * scale,
                new KeyRect(80 * scale, 168 * scale, 320 * scale, 224 * scale));
            for (int repeat = 0; repeat < 3; repeat++) {
                String word = "hello";
                double[] xs = new double[41], ys = new double[41], times = new double[41];
                KeyPoint first = centres.get('h'); xs[0] = first.getX(); ys[0] = first.getY();
                times[0] = 12000;
                for (int i = 1; i < word.length(); i++) {
                    KeyPoint a = centres.get(word.charAt(i-1)), b = centres.get(word.charAt(i));
                    for (int j = 1; j <= 10; j++) {
                        int index = (i-1)*10+j;
                        xs[index] = a.getX()+(b.getX()-a.getX())*j/10;
                        ys[index] = a.getY()+(b.getY()-a.getY())*j/10;
                        times[index] = 12000 + index * .016;
                    }
                }
                for (int count = 5; count < xs.length; count += 5)
                    client.swipe("", xs, ys, times, count, grid, false);
                java.util.List<String> result = client.swipe("", xs, ys, times, xs.length, grid, false);
                if (result.isEmpty() || !result.get(0).equals("hello"))
                    throw new AssertionError("Swipe after previews at scale " + scale + ": " + result);
            }
        }
    }

}

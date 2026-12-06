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
            long deadline = System.nanoTime() + 15_000_000_000L;
            TypingBackend.Result result;
            do {
                Thread.sleep(30);
                result = client.words("thank you so ", "", Collections.emptyList(), null, false);
            } while (result.getWords().isEmpty() && !failed.get() && System.nanoTime() < deadline);
            if (result.getWords().isEmpty() || !result.getWords().get(0).equals("much"))
                throw new AssertionError("IPC predictions: " + result);
            checkLearning(client);
            checkSwearSuggestions(client);
            checkSwipePreviews(client);
            client.close();
            if (!client.words("thank you so ", "", Collections.emptyList(), null, false).getWords().isEmpty())
                throw new AssertionError("Closed engine still receives text");
            client = new GboardClient(getTargetContext(), () -> { failed.set(true); return kotlin.Unit.INSTANCE; });
            deadline = System.nanoTime() + 15_000_000_000L;
            do {
                Thread.sleep(30);
                result = client.words("it is so ", "", Collections.emptyList(), null, false);
            } while (result.getWords().isEmpty() && System.nanoTime() < deadline);
            if (result.getWords().isEmpty() || !result.getWords().get(0).equals("nice"))
                throw new AssertionError("Reopened engine: " + result);
            assertLearned(client);
            if (!client.clearHistory()) throw new AssertionError("Clear learning failed");
            if (client.words("hello ", "", Collections.emptyList(), null, false).getWords().contains("zorvex"))
                throw new AssertionError("Cleared history still predicts learned word");
            assertSwipes(client, new String[]{"xelvix"});
            client.close(); client = null;
            report.putString("result", "PASS: installed APK import, private decoder service IPC, persistent learned completions/swipes/next words, personal dictionary swipes, clearing history, swear setting off/on for tap suggestions and swipe previews at two densities, engine shutdown and reopening");
            finish(-1, report);
        } catch (Throwable failure) {
            report.putString("result", "FAIL: " + failure);
            finish(0, report);
        } finally { if (client != null) client.close(); }
    }
    private static void checkLearning(GboardClient client) {
        if (!client.clearHistory()) throw new AssertionError("Initial clear failed");
        client.personalWords(Collections.emptyList());
        if (!client.words("thank you so ", "", Collections.emptyList(), null, false).getWords().contains("much"))
            throw new AssertionError("Empty personal dictionary broke prediction");
        client.personalWords(java.util.Arrays.asList("xelvix"));
        for (int i = 0; i < 130; i++) {
            client.learn("zorvex", "hello");
            // A query is also a barrier after the asynchronous committed-word update.
            client.words("hello ", "", Collections.emptyList(), null, false);
        }
        assertLearned(client);
    }

    private static void assertLearned(GboardClient client) {
        java.util.List<String> next = client.words("hello ", "", Collections.emptyList(), null, false).getWords();
        if (next.isEmpty() || !next.get(0).equals("zorvex")) throw new AssertionError("Learned next word: " + next);
        KeyGrid grid = GboardNative.Companion.getDefaultGrid();
        java.util.List<TypingBackend.Tap> taps = new java.util.ArrayList<>();
        for (char letter : "zor".toCharArray()) {
            KeyPoint p = grid.getCentres().get(letter);
            taps.add(new TypingBackend.Tap(String.valueOf(letter), p.getX(), p.getY()));
        }
        java.util.List<String> prefix = client.words("", "zor", taps, grid, false).getWords();
        if (!prefix.contains("zorvex")) throw new AssertionError("Learned completion: " + prefix);
        assertSwipes(client, new String[]{"zorvex", "xelvix"});
    }

    private static void assertSwipes(GboardClient client, String[] words) {
        KeyGrid grid = GboardNative.Companion.getDefaultGrid();
        for (String word : words) {
            int length = (word.length() - 1) * 10 + 1;
            double[] xs = new double[length], ys = new double[length];
            KeyPoint first = grid.getCentres().get(word.charAt(0)); xs[0] = first.getX(); ys[0] = first.getY();
            for (int i = 1; i < word.length(); i++) {
                KeyPoint a = grid.getCentres().get(word.charAt(i-1)), b = grid.getCentres().get(word.charAt(i));
                for (int j = 1; j <= 10; j++) {
                    int index = (i-1)*10+j;
                    xs[index] = a.getX()+(b.getX()-a.getX())*j/10;
                    ys[index] = a.getY()+(b.getY()-a.getY())*j/10;
                }
            }
            java.util.List<String> result = client.swipe("", xs, ys, null, length, grid, false);
            if (result.isEmpty() || !result.get(0).equals(word)) throw new AssertionError("Learned swipe: " + word + result);
        }
    }

    private static void checkSwearSuggestions(GboardClient client) {
        KeyGrid grid = GboardNative.Companion.getDefaultGrid();
        java.util.List<TypingBackend.Tap> taps = new java.util.ArrayList<>();
        for (char letter : "shi".toCharArray()) {
            KeyPoint point = grid.getCentres().get(letter);
            taps.add(new TypingBackend.Tap(String.valueOf(letter), point.getX(), point.getY()));
        }
        for (boolean swears : new boolean[]{false, true, false}) {
            java.util.List<String> words = client.words("", "shi", taps, grid, swears).getWords();
            if (words.isEmpty() || words.contains("shit") != swears)
                throw new AssertionError("Swear preference " + swears + ": " + words);
        }
    }

    private static void checkSwipePreviews(GboardClient client) {
        KeyGrid base = GboardNative.Companion.getDefaultGrid();
        for (double scale : new double[]{1.0, 3.0}) {
            java.util.Map<Character, KeyPoint> centres = new java.util.LinkedHashMap<>();
            for (java.util.Map.Entry<Character, KeyPoint> key : base.getCentres().entrySet())
                centres.put(key.getKey(), new KeyPoint(key.getValue().getX() * scale, key.getValue().getY() * scale));
            KeyGrid grid = new KeyGrid(centres, 40 * scale, 56 * scale,
                new KeyRect(80 * scale, 168 * scale, 320 * scale, 224 * scale));
            for (String word : new String[]{"hello", "shit"}) for (boolean swears : new boolean[]{false, true}) {
                int length = (word.length() - 1) * 10 + 1;
                double[] xs = new double[length], ys = new double[length], times = new double[length];
                KeyPoint first = centres.get(word.charAt(0)); xs[0] = first.getX(); ys[0] = first.getY();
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
                    client.swipe("", xs, ys, times, count, grid, swears);
                java.util.List<String> result = client.swipe("", xs, ys, times, xs.length, grid, swears);
                if (word.equals("shit") && !swears) {
                    if (result.contains(word)) throw new AssertionError("Blocked swipe: " + result);
                } else if (result.isEmpty() || !result.get(0).equals(word))
                    throw new AssertionError("Swipe after previews at scale " + scale + ": " + result);
            }
        }
    }

}

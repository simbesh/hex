package ly.anoma.hex.typing;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Run with app_process and the built Hex APK on the classpath. Only synthetic input. */
public final class NativeCheck {
    public static void main(String[] args) throws Exception {
        if (args.length > 1) {
            try (java.io.InputStream apk = new java.io.FileInputStream(args[1])) {
                GboardModelFile.INSTANCE.install(apk, new File(args[0]));
            }
        }
        GboardNative engine = new GboardNative(new File(args[0]));
        KeyGrid grid = GboardNative.Companion.getDefaultGrid();
        long start = System.nanoTime();
        String[][] contexts = {{"thank you so ", "much"}, {"it is so ", "nice"},
            {"I am going to ", "be"}, {"would you like to ", "go"}};
        for (String[] fixture : contexts) {
            System.out.println("Context fixture: " + fixture[0]);
            List<String> words = engine.words(fixture[0], "", Collections.emptyList(), grid, false).getWords();
            if (words.isEmpty() || !words.get(0).equals(fixture[1])) throw new AssertionError("Context: " + fixture[0] + words);
        }
        List<TypingBackend.Tap> taps = new ArrayList<>();
        for (char letter : "tge".toCharArray()) {
            KeyPoint p = grid.getCentres().get(letter);
            taps.add(new TypingBackend.Tap(String.valueOf(letter), p.getX(), p.getY()));
        }
        System.out.println("Tap fixture");
        TypingBackend.Result typed = engine.words("", "tge", taps, grid, false);
        if (!"the".equals(typed.getCorrection())) throw new AssertionError("Correction: " + typed);
        String word = "hello";
        double[] xs = new double[41], ys = new double[41];
        KeyPoint first = grid.getCentres().get(word.charAt(0)); xs[0] = first.getX(); ys[0] = first.getY();
        for (int i = 1; i < word.length(); i++) {
            KeyPoint a = grid.getCentres().get(word.charAt(i-1)), b = grid.getCentres().get(word.charAt(i));
            for (int j = 1; j <= 10; j++) {
                int index = (i-1)*10+j;
                xs[index] = a.getX()+(b.getX()-a.getX())*j/10;
                ys[index] = a.getY()+(b.getY()-a.getY())*j/10;
            }
        }
        System.out.println("Swipe fixture with previews");
        for (int count = 5; count < xs.length; count += 5) {
            System.out.println("Preview " + count + ": " + engine.swipe("", xs, ys, null, count, grid, false));
        }
        List<String> swipe = engine.swipe("", xs, ys, null, xs.length, grid, false);
        if (swipe.isEmpty() || !swipe.get(0).equals("hello")) throw new AssertionError("Swipe: " + swipe);
        for (int i = 0; i < 100; i++) {
            String[] fixture = contexts[i % contexts.length];
            if (!engine.words(fixture[0], "", Collections.emptyList(), grid, false).getWords().get(0).equals(fixture[1]))
                throw new AssertionError("Repeated context changed");
        }
        System.out.println("PASS: full context, native tap correction, native swipe; preview regression in " + (System.nanoTime()-start)/1000000 + " ms");
    }
}

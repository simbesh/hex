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
            report.putString("result", "PASS: installed APK import, private decoder service IPC, engine shutdown and reopening");
            finish(-1, report);
        } catch (Throwable failure) {
            report.putString("result", "FAIL: " + failure);
            finish(0, report);
        } finally { if (client != null) client.close(); }
    }
}

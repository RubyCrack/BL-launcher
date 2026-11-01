package com.ruben.launcherruby.core.prefs;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import java.io.File;
import java.nio.file.Files;
import java.lang.reflect.Proxy;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class ResetOrphanRegressionTest {
    @Test public void successfulRetryDeletesImagesForgottenByAnEarlierPartialReset() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        String prefix = "reset-orphan-audit-" + UUID.randomUUID() + "-";
        File directory = new File(app.getCacheDir(), prefix);
        assertTrue(directory.mkdirs());
        AtomicBoolean failRubenClearOnce = new AtomicBoolean(true);
        AtomicInteger failures = new AtomicInteger();
        Context context = new ContextWrapper(app) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getFilesDir() { return directory; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                SharedPreferences real = app.getSharedPreferences(prefix + name, mode);
                return (SharedPreferences) Proxy.newProxyInstance(getClassLoader(),
                        new Class[]{SharedPreferences.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("edit")) return method.invoke(real, args);
                    SharedPreferences.Editor editor = real.edit();
                    boolean[] clearing = {false};
                    return Proxy.newProxyInstance(getClassLoader(),
                            new Class[]{SharedPreferences.Editor.class}, (p, m, a) -> {
                        if (m.getName().equals("clear")) clearing[0] = true;
                        if (m.getName().equals("commit") && clearing[0]
                                && name.endsWith("_profile_ruben")
                                && failRubenClearOnce.compareAndSet(true, false)) {
                            // A failed commit may still update memory. The first store is already cleared.
                            editor.commit();
                            failures.incrementAndGet();
                            return false;
                        }
                        Object result = m.invoke(editor, a);
                        return result == editor ? p : result;
                    });
                });
            }
        };
        File image = new File(directory, "papa_wallpaper_custom_" + UUID.randomUUID() + ".jpg");
        Files.write(image.toPath(), new byte[]{1, 2, 3});
        SharedPreferences papa = context.getSharedPreferences(Prefs.FILE + "_profile_papa", 0);
        papa.edit().putString(Prefs.Key.WALLPAPER_PATH, image.getAbsolutePath()).commit();
        ProfilePrefsManager prefs = new ProfilePrefsManager(context);
        try {
            assertFalse("The second preference store must fail", prefs.clearAllSettings());
            assertEquals(1, failures.get());
            assertNull("The first clear already forgot the image", papa.getString(Prefs.Key.WALLPAPER_PATH, null));
            assertTrue("Failed reset keeps the image", image.isFile());

            assertTrue("The retry reports success", prefs.clearAllSettings());
            assertFalse("Successful retry must remove the old image", image.exists());
            assertNull(papa.getString(Prefs.Key.WALLPAPER_PATH, null));
        } finally {
            image.delete();
            directory.delete();
            for (String name : new String[]{Prefs.FILE, Prefs.FILE + "_profile_papa", Prefs.FILE + "_profile_ruben"}) {
                app.deleteSharedPreferences(prefix + name);
            }
        }
    }
}

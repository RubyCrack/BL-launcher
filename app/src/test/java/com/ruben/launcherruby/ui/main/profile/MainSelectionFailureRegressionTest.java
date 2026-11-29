package com.ruben.launcherruby.ui.main.profile;

import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;
import com.ruben.launcherruby.R;
import com.ruben.launcherruby.core.prefs.Prefs;
import com.ruben.launcherruby.ui.activities.MainActivity;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import kotlinx.coroutines.Job;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = MainSelectionFailureRegressionTest.App.class)
public class MainSelectionFailureRegressionTest {
    public static class App extends Application {
        volatile boolean fail;
        final AtomicInteger failedWrites = new AtomicInteger();

        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            SharedPreferences real = super.getSharedPreferences(name, mode);
            return (SharedPreferences) Proxy.newProxyInstance(getClassLoader(),
                    new Class[]{SharedPreferences.class}, (proxy, method, args) -> {
                if (!method.getName().equals("edit")) return method.invoke(real, args);
                SharedPreferences.Editor editor = real.edit();
                boolean[] profileWrite = {false};
                return Proxy.newProxyInstance(getClassLoader(),
                        new Class[]{SharedPreferences.Editor.class}, (p, m, a) -> {
                    if (m.getName().equals("putString") && Prefs.Key.PERFIL_ACTIVO.equals(a[0])) {
                        profileWrite[0] = true;
                    }
                    if (m.getName().equals("commit") && fail && profileWrite[0]) {
                        failedWrites.incrementAndGet();
                        return false;
                    }
                    Object result = m.invoke(editor, a);
                    return result == editor ? p : result;
                });
            });
        }
    }

    @Test public void failedSelectionAllowsAnotherProfileWithoutLeavingMain() throws Exception {
        verifyRetry(false);
    }

    @Test public void failedDirectLaunchRestoresSelectorAndAllowsAnotherProfile() throws Exception {
        verifyRetry(true);
    }

    private void verifyRetry(boolean directLaunch) throws Exception {
        App app = (App) RuntimeEnvironment.getApplication();
        app.getSharedPreferences(Prefs.FILE, 0).edit()
                .putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)
                .putString(Prefs.Key.PERFIL_POR_DEFECTO, "NONE")
                .putString(Prefs.Key.NOMBRE_PAPA, "Carlos")
                .putString(Prefs.Key.MOTION_MODE, "off").commit();
        app.fail = directLaunch;
        Intent intent = directLaunch ? MainActivity.Companion.launchProfileIntent(app, "PAPA")
                : MainActivity.Companion.profileSelectorIntent(app);
        ActivityController<MainActivity> fixture = Robolectric.buildActivity(MainActivity.class, intent)
                .create().start().resume();
        MainActivity main = fixture.get();
        try {
            if (!directLaunch) {
                app.fail = true;
                main.findViewById(R.id.profilePapaContent).performClick();
            }
            Job failedJob = awaitLaunch(main);
            assertTrue("The failed save must be exercised", app.failedWrites.get() > 0);
            assertNotNull("Failure must leave the selector visible", main.findViewById(R.id.btnRuben));
            assertEquals(1f, main.findViewById(R.id.btnRuben).getAlpha(), 0f);
            assertEquals(0f, main.findViewById(R.id.btnRuben).getTranslationX(), 0f);
            assertEquals("Carlos", ((android.widget.TextView) main.findViewById(R.id.txtNombrePapa)).getText().toString());

            app.fail = false;
            main.findViewById(R.id.profileRubenContent).performClick();
            Job retry = awaitLaunch(main);
            assertNotSame("Retry must create another launch", failedJob, retry);
            assertEquals("RUBEN", app.getSharedPreferences(Prefs.FILE, 0)
                    .getString(Prefs.Key.PERFIL_ACTIVO, null));
            assertNotNull("Retry must navigate", Shadows.shadowOf(main).getNextStartedActivity());
        } finally {
            app.fail = false;
            fixture.pause().stop().destroy();
        }
    }

    private Job awaitLaunch(MainActivity main) throws Exception {
        Field controllerField = MainActivity.class.getDeclaredField("profileLaunchController");
        controllerField.setAccessible(true);
        Field jobField = MainProfileLaunchController.class.getDeclaredField("launchJob");
        jobField.setAccessible(true);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Job job = (Job) jobField.get(controllerField.get(main));
            if (job != null && job.isCompleted()) return job;
            Thread.yield();
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Profile launch did not complete");
    }
}

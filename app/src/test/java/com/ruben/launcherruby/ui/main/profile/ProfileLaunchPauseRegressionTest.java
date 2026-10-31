package com.ruben.launcherruby.ui.main.profile;
import android.app.Application;
import android.content.SharedPreferences;
import android.content.Intent;
import android.os.Looper;
import com.ruben.launcherruby.core.prefs.Prefs;
import com.ruben.launcherruby.ui.activities.MainActivity;
import java.lang.reflect.*;
import java.util.concurrent.*;
import kotlinx.coroutines.Job;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, application=ProfileLaunchPauseRegressionTest.App.class)
public class ProfileLaunchPauseRegressionTest {
 public static class App extends Application {
  boolean armed;
  CountDownLatch committing = new CountDownLatch(1), release = new CountDownLatch(1), committed = new CountDownLatch(1);
  @Override public SharedPreferences getSharedPreferences(String name, int mode) {
   SharedPreferences real = super.getSharedPreferences(name,mode);
   return (SharedPreferences) Proxy.newProxyInstance(getClassLoader(),new Class[]{SharedPreferences.class},(proxy,method,args)-> {
    if (!method.getName().equals("edit")) return method.invoke(real,args);
    SharedPreferences.Editor editor=real.edit();
    boolean[] profileWrite={false};
    return Proxy.newProxyInstance(getClassLoader(),new Class[]{SharedPreferences.Editor.class},(p,m,a)-> {
     if (m.getName().equals("putString") && Prefs.Key.PERFIL_ACTIVO.equals(a[0])) profileWrite[0]=true;
     if (m.getName().equals("commit") && armed && profileWrite[0]) { committing.countDown(); if(!release.await(5,TimeUnit.SECONDS)) throw new AssertionError("timeout"); }
     Object result=m.invoke(editor,a);if (m.getName().equals("commit") && armed && profileWrite[0]) committed.countDown();return result==editor?p:result;
    });
   });
  }
 }
 @Test public void pausedInitialLaunchRestoresSelectorOnResume() throws Exception {
  App app=(App)RuntimeEnvironment.getApplication();
  app.getSharedPreferences(Prefs.FILE,0).edit().putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1,true).putString(Prefs.Key.PERFIL_POR_DEFECTO,"NONE").commit();
  app.armed=true;
  Intent intent=new Intent(app,MainActivity.class).putExtra("com.ruben.launcherruby.extra.LAUNCH_PROFILE","PAPA");
  ActivityController<MainActivity> fixture=Robolectric.buildActivity(MainActivity.class,intent).create().start().resume();
  MainActivity main=fixture.get();
  try {
   Shadows.shadowOf(Looper.getMainLooper()).idle();
   assertTrue(app.committing.await(5,TimeUnit.SECONDS));
   Field binding=MainActivity.class.getDeclaredField("binding");binding.setAccessible(true);
   assertNull(binding.get(main));
   fixture.pause();
   app.release.countDown();
   assertTrue(app.committed.await(5,TimeUnit.SECONDS));
   Field c=MainActivity.class.getDeclaredField("profileLaunchController");c.setAccessible(true);
   Field jf=MainProfileLaunchController.class.getDeclaredField("launchJob");jf.setAccessible(true);
   long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
   while (System.nanoTime()<end) { Shadows.shadowOf(Looper.getMainLooper()).idle();Job job=(Job)jf.get(c.get(main));if(job==null||job.isCompleted()) break;Thread.yield(); }
   fixture.resume();Shadows.shadowOf(Looper.getMainLooper()).idle();
   assertNotNull("Resume must recover the selector", binding.get(main));
   assertNull(Shadows.shadowOf(main).getNextStartedActivity());
   assertEquals("PAPA",app.getSharedPreferences(Prefs.FILE,0).getString(Prefs.Key.PERFIL_ACTIVO,null));
   assertFalse(main.isFinishing());
  } finally {app.release.countDown();app.armed=false;fixture.pause().stop().destroy();}
 }
}

package com.ruben.launcherruby.hardware.jancar.bluetooth;

import android.app.Application;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import com.ruben.launcherruby.features.phone.CallCardState;
import kotlinx.coroutines.flow.MutableStateFlow;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28}, application = Application.class)
public class BluetoothPowerOffRegressionTest {
    private static Field field(String name) throws Exception {
        Field field = JancarBluetoothClient.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
    private interface ParcelWriter { void write(Parcel data); }
    private static void send(IBinder callback, int code, ParcelWriter writer) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("com.jancar.btservice.bluetooth.IBluetoothCallback");
            writer.write(data);
            data.setDataPosition(0);
            assertTrue(callback.transact(code, data, reply, 0));
            reply.setDataPosition(0);
            reply.readException();
        } finally { data.recycle(); reply.recycle(); }
    }
    @Test public void powerOffClearsCallAndA2dpWithoutDisconnectingBinder() throws Exception {
        JancarBluetoothClient client = JancarBluetoothClient.INSTANCE;
        Field binderField = field("serviceBinder");
        Object originalBinder = binderField.get(null);
        @SuppressWarnings("unchecked")
        MutableStateFlow<JancarBluetoothClient.BtSnapshot> flow =
            (MutableStateFlow<JancarBluetoothClient.BtSnapshot>) field("_snapshot").get(null);
        JancarBluetoothClient.BtSnapshot original = flow.getValue();
        IBinder owner = new Binder();
        Method create = JancarBluetoothClient.class.getDeclaredMethod("createCallback", IBinder.class, long.class);
        create.setAccessible(true);
        try {
            flow.setValue(new JancarBluetoothClient.BtSnapshot());
            binderField.set(null, owner);
            IBinder callback = (IBinder) create.invoke(client, owner, field("callbackGeneration").getLong(null));
            send(callback, 2, data -> { data.writeInt(4); data.writeString("123"); data.writeString("Fixture"); });
            send(callback, 4, data -> { data.writeInt(4); data.writeInt(0); });
            send(callback, 5, data -> { data.writeString("Track"); data.writeString("Artist"); data.writeString("Album"); data.writeLong(9000L); });
            send(callback, 8, data -> data.writeInt(0));
            JancarBluetoothClient.BtSnapshot result = flow.getValue();
            boolean callVisible = CallCardState.Companion.from(result.getCallStatus(), result.getCallNumber(), result.getCallName()).getVisible();
            BluetoothConnectionState indicator = BluetoothConnectionResolver.INSTANCE.resolve(
                result.getA2dpConnected(), () -> BluetoothConnectionState.OFF);
            assertFalse(callVisible);
            assertEquals("", result.getCallNumber());
            assertEquals("", result.getMusicTitle());
            assertEquals(-1L, result.getMusicDurationMs());
            assertEquals(BluetoothConnectionState.OFF, indicator);
            assertSame(owner, binderField.get(null));
            send(callback, 2, data -> { data.writeInt(4); data.writeString("123"); data.writeString("Late"); });
            send(callback, 4, data -> { data.writeInt(4); data.writeInt(0); });
            assertEquals(-1, flow.getValue().getCallStatus());
            assertNotEquals(Boolean.TRUE, flow.getValue().getA2dpConnected());
            send(callback, 8, data -> data.writeInt(1));
            send(callback, 2, data -> { data.writeInt(4); data.writeString("123"); data.writeString("New"); });
            send(callback, 4, data -> { data.writeInt(4); data.writeInt(0); });
            assertEquals(4, flow.getValue().getCallStatus());
            assertEquals(Boolean.TRUE, flow.getValue().getA2dpConnected());
        } finally { binderField.set(null, originalBinder); flow.setValue(original); }
    }

    @Test public void hfpDisconnectClearsActiveCallWithoutDisconnectingBinder() throws Exception {
        JancarBluetoothClient client = JancarBluetoothClient.INSTANCE;
        Field binderField = field("serviceBinder");
        Object originalBinder = binderField.get(null);
        @SuppressWarnings("unchecked")
        MutableStateFlow<JancarBluetoothClient.BtSnapshot> flow =
            (MutableStateFlow<JancarBluetoothClient.BtSnapshot>) field("_snapshot").get(null);
        JancarBluetoothClient.BtSnapshot original = flow.getValue();
        IBinder owner = new Binder();
        Method create = JancarBluetoothClient.class.getDeclaredMethod("createCallback", IBinder.class, long.class);
        create.setAccessible(true);
        try {
            flow.setValue(new JancarBluetoothClient.BtSnapshot());
            binderField.set(null, owner);
            IBinder callback = (IBinder) create.invoke(client, owner, field("callbackGeneration").getLong(null));
            send(callback, 1, data -> { data.writeInt(2); data.writeString("AA:BB:CC:DD:EE:FF"); data.writeString("Phone"); });
            send(callback, 2, data -> { data.writeInt(4); data.writeString("123"); data.writeString("Caller"); });
            assertTrue(CallCardState.Companion.from(
                flow.getValue().getCallStatus(),
                flow.getValue().getCallNumber(),
                flow.getValue().getCallName()
            ).getVisible());

            send(callback, 1, data -> { data.writeInt(0); data.writeString(""); data.writeString(""); });
            JancarBluetoothClient.BtSnapshot disconnected = flow.getValue();
            assertEquals(0, disconnected.getConnStatus());
            assertEquals(0, disconnected.getCallStatus());
            assertEquals("", disconnected.getCallNumber());
            assertEquals("", disconnected.getCallName());
            assertFalse(CallCardState.Companion.from(
                disconnected.getCallStatus(),
                disconnected.getCallNumber(),
                disconnected.getCallName()
            ).getVisible());
            assertSame(owner, binderField.get(null));
        } finally { binderField.set(null, originalBinder); flow.setValue(original); }
    }
}

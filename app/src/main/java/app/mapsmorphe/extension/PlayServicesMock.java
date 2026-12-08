package app.mapsmorphe.extension;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.location.Location;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

/**
 * Google Play services' own location, mocked while the spoof is on.
 * <p>
 * Apps that ask Play services for the location (Google's own Maps among them) get its fused location, which is worked
 * out from Wi-Fi and cell towers as well as from GPS. Android's mock providers only stand in for the latter, so those
 * apps jumped to the real place now and then. Play services' mock mode, which a mock location app turns on for it, makes
 * its fused location give only what that app sets.
 * <p>
 * The patched Maps' own Play services calls go to MicroG-RE, so this speaks Play services' binder protocol itself: it
 * asks its service broker for the location manager service, then calls that service's setMockMode and setMockLocation.
 * The interfaces' names, transaction numbers and parcel layout are those MicroG-RE implements for the same calls.
 * Play services drops the mock mode by itself if this process dies.
 * <p>
 * Calls are made on the spoof's thread, and the callbacks hand over to it; only {@link #stop} may also come from
 * whoever turns the spoof off.
 */
final class PlayServicesMock {
    private PlayServicesMock() {
    }

    private static final String TAG = "MapsMorphe";

    // Built at run time: the GmsCore patch renames Google's package in the app's string constants, and these must name
    // Google's own.
    private static final String GOOGLE = String.join(".", "com", "google", "android");
    private static final String PACKAGE = GOOGLE + ".gms";
    private static final String ACTION = GOOGLE + ".location.internal.GoogleLocationManagerService.START";
    private static final String BROKER = PACKAGE + ".common.internal.IGmsServiceBroker";
    private static final String CALLBACKS = PACKAGE + ".common.internal.IGmsCallbacks";
    private static final String LOCATION = PACKAGE + ".location.internal.IGoogleLocationManagerService";

    private static final int GET_SERVICE = 46, SET_MOCK_MODE = 12, SET_MOCK_LOCATION = 13;
    /** The location manager service's number at the broker. */
    private static final int LOCATION_SERVICE_ID = 23;
    /** The version a client says its Play services library is: an old one, which every Play services still serves. */
    private static final int CLIENT_VERSION = 12451000;
    /** SafeParcelable's marker of a whole object, and of a field whose size follows. */
    private static final int OBJECT = 0x4F45, SIZE_FOLLOWS = 0xFFFF0000;

    private static Handler handler;
    private static volatile ServiceConnection connection;
    /** The location manager service, once the broker has given it and it is in mock mode. */
    private static volatile IBinder service;

    /** Connects and turns mock mode on. Does nothing without Play services, or where it is connected already. */
    static void start(Context context, Handler spoof) {
        if (connection != null) return;
        handler = spoof;
        ServiceConnection made = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder broker) {
                spoof.post(() -> {
                    if (connection == this) askForService(context, broker);
                });
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                spoof.post(() -> {
                    if (connection == this) service = null;
                });
            }
        };
        try {
            connection = made;
            if (!context.bindService(new Intent(ACTION).setPackage(PACKAGE), made, Context.BIND_AUTO_CREATE)) {
                Log.i(TAG, "location spoof: no Play services to mock");
                stop(context);
            }
        } catch (Throwable t) {
            Log.w(TAG, "location spoof: Play services", t);
            connection = null;
        }
    }

    /** Turns mock mode off and lets Play services go. */
    static void stop(Context context) {
        if (service != null) setMockMode(false);
        service = null;
        ServiceConnection made = connection;
        connection = null;
        if (made == null) return;
        try {
            context.unbindService(made);
        } catch (IllegalArgumentException ignored) {
            // Never bound.
        }
    }

    /** Sets Play services' fused location, while it is in mock mode. */
    static void set(Location location) {
        if (service == null) return;
        call(SET_MOCK_LOCATION, data -> {
            data.writeInt(1);
            location.writeToParcel(data, 0);
        });
    }

    private static boolean setMockMode(boolean on) {
        return call(SET_MOCK_MODE, data -> data.writeInt(on ? 1 : 0));
    }

    private interface Arguments {
        void write(Parcel data);
    }

    private static boolean call(int code, Arguments arguments) {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(LOCATION);
            arguments.write(data);
            service.transact(code, data, reply, 0);
            reply.readException();
            return true;
        } catch (Throwable t) {
            // Not the mock location app any more, or Play services is gone: nothing more is sent to it.
            Log.w(TAG, "location spoof: Play services call " + code, t);
            service = null;
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** Asks the broker for the location manager service, which comes back to [callbacks]. */
    private static void askForService(Context context, IBinder broker) {
        Binder callbacks = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                // 1 and 3: the service is ready, without and with connection details. 2: an account was checked.
                if (code < 1 || code > 3) return super.onTransact(code, data, reply, flags);
                data.enforceInterface(CALLBACKS);
                if (code != 2) {
                    int status = data.readInt();
                    IBinder given = data.readStrongBinder();
                    handler.post(() -> ready(status, given));
                }
                if (reply != null) reply.writeNoException();
                return true;
            }
        };
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BROKER);
            data.writeStrongBinder(callbacks);
            // A GetServiceRequest, as a SafeParcelable: each field its number and size, then its value.
            data.writeInt(1);
            int request = open(data, OBJECT);
            writeInt(data, 1, 6); // the request's version
            writeInt(data, 2, LOCATION_SERVICE_ID);
            writeInt(data, 3, CLIENT_VERSION);
            int field = open(data, 4);
            data.writeString(context.getPackageName());
            close(data, field);
            writeEmptyArray(data, 6); // scopes
            field = open(data, 7);
            data.writeBundle(new Bundle()); // extras
            close(data, field);
            writeEmptyArray(data, 10); // default features
            writeEmptyArray(data, 11); // features the calls need
            close(data, request);
            broker.transact(GET_SERVICE, data, reply, 0);
            reply.readException();
        } catch (Throwable t) {
            Log.w(TAG, "location spoof: Play services broker", t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static void ready(int status, IBinder given) {
        if (connection == null) return;
        if (status != 0 || given == null) {
            Log.w(TAG, "location spoof: Play services gave no location service, status " + status);
            return;
        }
        service = given;
        if (setMockMode(true)) Log.i(TAG, "location spoof: Play services' location is mocked");
    }

    private static void writeInt(Parcel data, int number, int value) {
        data.writeInt(4 << 16 | number);
        data.writeInt(value);
    }

    private static void writeEmptyArray(Parcel data, int number) {
        int field = open(data, number);
        data.writeInt(0);
        close(data, field);
    }

    /** Starts a field whose size is not known yet; returns where it starts, for {@link #close}. */
    private static int open(Parcel data, int number) {
        data.writeInt(SIZE_FOLLOWS | number);
        data.writeInt(0);
        return data.dataPosition();
    }

    private static void close(Parcel data, int start) {
        int end = data.dataPosition();
        data.setDataPosition(start - 4);
        data.writeInt(end - start);
        data.setDataPosition(end);
    }
}

package cz.netkit.app.test;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.VpnService;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.ResultReceiver;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.IOException;
import java.net.InetAddress;
import java.util.Arrays;

/** Runs under the test APK UID. No socket, gateway or forwarding; READ consumes one TUN frame. */
public final class WolTestVpnService extends VpnService {
    static final String APP = "cz.netkit.app";
    static final String ADDRESS = "198.51.100.1";
    static final int OPEN = IBinder.FIRST_CALL_TRANSACTION;
    static final int READ = OPEN + 1;
    static final int CLOSE = READ + 1;
    private static final String CONTROL = "cz.netkit.app.test.WOL_VPN_CONTROL";
    private ParcelFileDescriptor tun;
    private final byte[] frame = new byte[1500];

    // Instrumentation runs under the target UID, which cannot bind BIND_VPN_SERVICE.
    // The signature-protected test component binds locally and lends only this fixture's controls.
    public static final class Control extends Service {
        private boolean bound;
        private ResultReceiver ready;
        private final ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                Bundle data = new Bundle();
                data.putBinder("vpn", service);
                ready.send(0, data);
            }
            @Override public void onServiceDisconnected(ComponentName name) {}
        };
        @Override public IBinder onBind(Intent intent) {
            ready = intent.getParcelableExtra("ready");
            if (ready == null) return null;
            bound = bindService(new Intent(this, WolTestVpnService.class).setAction(CONTROL),
                    connection, Context.BIND_AUTO_CREATE);
            if (!bound) ready.send(1, Bundle.EMPTY);
            return new Binder();
        }
        @Override public void onDestroy() {
            if (bound) unbindService(connection);
            super.onDestroy();
        }
    }

    private final Binder commands = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code < OPEN || code > CLOSE) return super.onTransact(code, data, reply, flags);
            long identity = Binder.clearCallingIdentity();
            try {
                Bundle result = command(code);
                reply.writeNoException();
                reply.writeBundle(result);
            } catch (Exception failure) {
                throw new IllegalStateException("WoL test VPN command failed", failure);
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
            return true;
        }
    };

    private synchronized Bundle command(int code) throws Exception {
        if (code == OPEN) {
            if (tun != null || prepare(this) != null) throw new IllegalStateException("Check ACTIVATE_VPN");
            tun = new Builder().setSession("NetKit WoL test").setMtu(frame.length)
                    .addAddress(ADDRESS, 32).addRoute("198.51.100.0", 24)
                    .addAllowedApplication(APP).allowBypass().establish();
            if (tun == null) throw new IllegalStateException("VPN consent revoked");
        } else if (code == CLOSE) {
            closeTunnel();
        } else {
            if (tun == null) throw new IllegalStateException("Capture is closed");
            try {
                int count = Os.read(tun.getFileDescriptor(), frame, 0, frame.length);
                if (count <= 0) throw new IOException("TUN reached EOF");
                return packet(count);
            } catch (ErrnoException error) {
                if (error.errno != OsConstants.EAGAIN) throw error;
            }
        }
        return Bundle.EMPTY;
    }

    private int unsigned16(int index) {
        return ((frame[index] & 255) << 8) | (frame[index + 1] & 255);
    }

    private Bundle packet(int count) throws IOException {
        Bundle packet = new Bundle();
        packet.putBoolean("frame", true);
        if (count < 20 || (frame[0] >>> 4) != 4) return packet;
        int header = (frame[0] & 15) * 4;
        int total = unsigned16(2);
        if (header < 20 || total < header || total > count) throw new IOException("Incomplete IPv4");
        int protocol = frame[9] & 255;
        if (protocol != 17 && protocol != 6) return packet;
        if ((unsigned16(6) & 0x3fff) != 0 || total < header + (protocol == 17 ? 8 : 20))
            throw new IOException("Fragmented or truncated test datagram");
        packet.putString("ip", InetAddress.getByAddress(Arrays.copyOfRange(frame, 16, 20)).getHostAddress());
        packet.putInt("port", unsigned16(header + 2));
        if (protocol == 17) {
            int length = unsigned16(header + 4);
            if (length < 8 || header + length > total) throw new IOException("Invalid UDP length");
            packet.putByteArray("udp", Arrays.copyOfRange(frame, header + 8, header + length));
        } else {
            packet.putBoolean("syn", (frame[header + 13] & 2) != 0);
        }
        return packet;
    }

    private synchronized void closeTunnel() {
        if (tun != null) {
            try { tun.close(); }
            catch (IOException error) { throw new IllegalStateException(error); }
            finally { tun = null; }
        }
    }

    @Override public IBinder onBind(Intent intent) {
        return CONTROL.equals(intent.getAction()) ? commands : super.onBind(intent);
    }
    @Override public boolean onUnbind(Intent intent) {
        if (CONTROL.equals(intent.getAction())) closeTunnel();
        return super.onUnbind(intent);
    }
    @Override public void onRevoke() { closeTunnel(); super.onRevoke(); }
    @Override public void onDestroy() { closeTunnel(); super.onDestroy(); }
}

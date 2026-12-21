package com.joemobetta.accounts;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Runs in the Work profile. It finds a pending add/remove request from the
 * personal copy and, for an add, streams the APK files into a PackageInstaller
 * session in the Work profile.
 */
public final class ApkTransferClient {
    private static final int CONNECT_TIMEOUT_MS = 350;
    private static final int PROBE_READ_TIMEOUT_MS = 1200;
    private static final int FETCH_READ_TIMEOUT_MS = 30000;
    private static final long MAX_FILE_BYTES = 1536L * 1024L * 1024L;

    private ApkTransferClient() {
    }

    public interface Progress {
        void onProgress(String message);
    }

    public static final class Pending {
        public final int port;
        public final String mode;
        public final String packageName;
        public final String label;

        Pending(int port, String mode, String packageName, String label) {
            this.port = port;
            this.mode = mode;
            this.packageName = packageName;
            this.label = label;
        }
    }

    /** Returns the request waiting in the personal copy, or null if there is none. */
    public static Pending probePending(Context context) {
        for (int port : ApkTransferServer.PORTS) {
            try (Socket socket = connect(port)) {
                socket.setSoTimeout(PROBE_READ_TIMEOUT_MS);
                DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                authenticate(context, in, out);

                out.writeUTF("PENDING");
                out.flush();
                if (!"OK".equals(in.readUTF())) {
                    continue;
                }
                String mode = in.readUTF();
                String packageName = in.readUTF();
                String label = in.readUTF();
                boolean validMode = ApkTransferServer.MODE_INSTALL.equals(mode)
                        || ApkTransferServer.MODE_UNINSTALL.equals(mode);
                if (validMode && packageName != null && !packageName.isEmpty()) {
                    return new Pending(port, mode, packageName, label == null || label.isEmpty() ? packageName : label);
                }
            } catch (Exception ignored) {
                // This port is not our personal copy. Try the next one.
            }
        }
        return null;
    }

    /**
     * Fetches the pending app from the personal copy and commits it to
     * PackageInstaller in this (Work) profile. The install result is delivered
     * to {@link InstallResultReceiver}.
     */
    public static void installFromPersonal(Context context, int port, String expectedPackage, Progress progress)
            throws IOException {
        try (Socket socket = connect(port)) {
            socket.setSoTimeout(FETCH_READ_TIMEOUT_MS);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            authenticate(context, in, out);

            out.writeUTF("FETCH");
            out.flush();
            String status = in.readUTF();
            if (!"OK".equals(status)) {
                String message = in.readUTF();
                throw new IOException(message == null || message.isEmpty() ? "The app transfer was refused." : message);
            }

            int count = in.readInt();
            if (count < 1 || count > 24) {
                throw new IOException("The app transfer had an unexpected file count.");
            }

            String[] names = new String[count];
            long[] sizes = new long[count];
            Set<String> seen = new HashSet<>();
            long total = 0;
            for (int i = 0; i < count; i++) {
                String name = in.readUTF();
                long size = in.readLong();
                if (name == null || name.isEmpty() || name.length() > 100
                        || name.contains("/") || name.contains("\\")
                        || !name.toLowerCase(Locale.US).endsWith(".apk")
                        || !seen.add(name)
                        || size <= 0 || size > MAX_FILE_BYTES) {
                    throw new IOException("The app transfer contained an invalid file.");
                }
                names[i] = name;
                sizes[i] = size;
                total += size;
            }

            PackageInstaller.Session session = null;
            try {
                PackageInstaller installer = context.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params =
                        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setSize(total);
                int sessionId = installer.createSession(params);
                session = installer.openSession(sessionId);

                progress.onProgress(count == 1
                        ? "Copying the app..."
                        : "Copying " + count + " app files...");
                byte[] buffer = new byte[64 * 1024];
                for (int i = 0; i < count; i++) {
                    try (OutputStream fileOut = session.openWrite(names[i], 0, sizes[i])) {
                        long remaining = sizes[i];
                        while (remaining > 0) {
                            int request = (int) Math.min(buffer.length, remaining);
                            int read = in.read(buffer, 0, request);
                            if (read == -1) {
                                throw new IOException("The app transfer stopped early.");
                            }
                            fileOut.write(buffer, 0, read);
                            remaining -= read;
                        }
                        session.fsync(fileOut);
                    }
                }

                progress.onProgress("Installing...");

                Intent resultIntent = new Intent(context, InstallResultReceiver.class)
                        .setAction(InstallResultReceiver.ACTION_INSTALL_RESULT)
                        .putExtra(InstallResultReceiver.EXTRA_PACKAGE, expectedPackage)
                        .putExtra(InstallResultReceiver.EXTRA_MODE, ApkTransferServer.MODE_INSTALL);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    flags |= PendingIntent.FLAG_MUTABLE;
                }
                PendingIntent resultPendingIntent =
                        PendingIntent.getBroadcast(context, 2001, resultIntent, flags);
                session.commit(resultPendingIntent.getIntentSender());
                session = null;
            } catch (IOException | RuntimeException e) {
                if (session != null) {
                    try {
                        session.abandon();
                    } catch (RuntimeException ignored) {
                    }
                }
                throw e;
            }
        }
    }

    private static Socket connect(int port) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), CONNECT_TIMEOUT_MS);
            return socket;
        } catch (IOException e) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            throw e;
        }
    }

    private static void authenticate(Context context, DataInputStream in, DataOutputStream out) throws IOException {
        byte[] secret = TransferCrypto.signingSecret(context);
        byte[] nonce = new byte[32];
        in.readFully(nonce);
        out.write(TransferCrypto.hmac(secret, nonce));
        out.flush();
    }
}

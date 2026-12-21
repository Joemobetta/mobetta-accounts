package com.joemobetta.accounts;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs in the personal profile while the user completes an add/remove request
 * on the Work side. It serves the selected app's APK files over a private
 * loopback socket. The client must prove it has the same app signing key.
 */
public final class ApkTransferServer {
    public static final String MODE_INSTALL = "INSTALL";
    public static final String MODE_UNINSTALL = "UNINSTALL";
    public static final int[] PORTS = {48765, 48766, 48767, 48768, 48769, 48770, 48771, 48772};

    private static final String TAG = "MobettaTransfer";
    private static final long LIFETIME_MS = 2 * 60 * 1000L;
    private static final long MAX_FILE_BYTES = 1536L * 1024L * 1024L;

    private final Context appContext;
    private final String mode;
    private final String packageName;
    private final String label;
    private final byte[] secret;
    private final SecureRandom random = new SecureRandom();

    private ServerSocket serverSocket;
    private int port;
    private volatile boolean running;
    private long stopAt;
    private ExecutorService workers;

    public ApkTransferServer(Context context, String mode, String packageName, String label) throws IOException {
        this.appContext = context.getApplicationContext();
        this.mode = mode;
        this.packageName = packageName;
        this.label = label;
        this.secret = TransferCrypto.signingSecret(this.appContext);
    }

    public synchronized void start() throws IOException {
        if (running) {
            return;
        }
        IOException lastError = null;
        for (int candidate : PORTS) {
            ServerSocket socket = null;
            try {
                socket = new ServerSocket();
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), candidate), 8);
                serverSocket = socket;
                port = candidate;
                break;
            } catch (IOException e) {
                lastError = e;
                if (socket != null) {
                    try {
                        socket.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }
        if (serverSocket == null) {
            throw lastError != null ? lastError : new IOException("No local port is free");
        }

        running = true;
        stopAt = SystemClock.elapsedRealtime() + LIFETIME_MS;
        final AtomicInteger threadNumber = new AtomicInteger(1);
        workers = Executors.newCachedThreadPool(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "mobetta-transfer-" + threadNumber.getAndIncrement());
                thread.setDaemon(true);
                return thread;
            }
        });

        Thread acceptThread = new Thread(this::acceptLoop, "mobetta-transfer-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public synchronized int getPort() {
        return port;
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        if (workers != null) {
            workers.shutdownNow();
            workers = null;
        }
    }

    private void acceptLoop() {
        while (running) {
            if (SystemClock.elapsedRealtime() > stopAt) {
                stop();
                break;
            }
            try {
                serverSocket.setSoTimeout(1000);
                final Socket socket = serverSocket.accept();
                ExecutorService pool = workers;
                if (pool != null) {
                    pool.execute(() -> handleClient(socket));
                } else {
                    closeQuietly(socket);
                }
            } catch (SocketTimeoutException ignored) {
                // Check the lifetime and keep waiting.
            } catch (IOException e) {
                if (running) {
                    Log.d(TAG, "Transfer server stopped listening: " + e.getMessage());
                }
                break;
            }
        }
    }

    private void handleClient(Socket socket) {
        try (Socket client = socket) {
            client.setSoTimeout(15000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(client.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(client.getOutputStream()));

            byte[] nonce = new byte[32];
            random.nextBytes(nonce);
            out.write(nonce);
            out.flush();

            byte[] clientMac = new byte[32];
            in.readFully(clientMac);
            byte[] expectedMac = TransferCrypto.hmac(secret, nonce);
            if (!MessageDigest.isEqual(clientMac, expectedMac)) {
                return;
            }

            String command = in.readUTF();
            if ("PENDING".equals(command)) {
                out.writeUTF("OK");
                out.writeUTF(mode);
                out.writeUTF(packageName);
                out.writeUTF(label);
                out.flush();
            } else if ("FETCH".equals(command)) {
                serveApks(out);
            } else {
                out.writeUTF("ERR");
                out.writeUTF("Unknown request.");
                out.flush();
            }
        } catch (Exception e) {
            Log.d(TAG, "Transfer connection ended: " + e.getMessage());
        }
    }

    private void serveApks(DataOutputStream out) throws IOException {
        if (!MODE_INSTALL.equals(mode)) {
            out.writeUTF("ERR");
            out.writeUTF("No app is waiting to be added.");
            out.flush();
            return;
        }

        List<File> apks = apkFiles(packageName);
        if (apks.isEmpty()) {
            out.writeUTF("ERR");
            out.writeUTF("The app files could not be read on this phone.");
            out.flush();
            return;
        }

        List<String> names = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (int i = 0; i < apks.size(); i++) {
            names.add(uniqueName(apks.get(i), i, used));
        }

        out.writeUTF("OK");
        out.writeInt(apks.size());
        for (int i = 0; i < apks.size(); i++) {
            out.writeUTF(names.get(i));
            out.writeLong(apks.get(i).length());
        }
        out.flush();

        byte[] buffer = new byte[64 * 1024];
        for (File apk : apks) {
            try (InputStream input = new FileInputStream(apk)) {
                int read;
                while ((read = input.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
        }
        out.flush();
    }

    private List<File> apkFiles(String targetPackage) {
        List<File> candidates = new ArrayList<>();
        try {
            PackageInfo info = appContext.getPackageManager().getPackageInfo(targetPackage, 0);
            ApplicationInfo appInfo = info.applicationInfo;
            if (appInfo == null) {
                return new ArrayList<>();
            }
            if (appInfo.sourceDir != null) {
                candidates.add(new File(appInfo.sourceDir));
            }
            if (appInfo.splitSourceDirs != null) {
                for (String split : appInfo.splitSourceDirs) {
                    if (split != null) {
                        candidates.add(new File(split));
                    }
                }
            }
        } catch (PackageManager.NameNotFoundException e) {
            return new ArrayList<>();
        }

        if (candidates.isEmpty()) {
            return new ArrayList<>();
        }
        for (File file : candidates) {
            if (!file.isFile() || !file.canRead()
                    || file.length() <= 0 || file.length() > MAX_FILE_BYTES) {
                return new ArrayList<>();
            }
        }
        return candidates;
    }

    private static String uniqueName(File file, int index, Set<String> used) {
        String name = file.getName().replaceAll("[^A-Za-z0-9._-]", "_");
        if (!name.toLowerCase(Locale.US).endsWith(".apk")) {
            name = name + ".apk";
        }
        if (name.length() > 80) {
            name = name.substring(name.length() - 80);
        }
        String candidate = index == 0 ? name : index + "_" + name;
        int suffix = 1;
        while (!used.add(candidate)) {
            candidate = index + "_" + (suffix++) + "_" + name;
        }
        return candidate;
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}

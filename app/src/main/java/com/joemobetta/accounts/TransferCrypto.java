package com.joemobetta.accounts;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The personal and Work copies of the app share the same signing certificate.
 * They use a hash of that certificate as a local secret so only the two copies
 * can talk to each other over the loopback connection.
 */
final class TransferCrypto {
    private TransferCrypto() {
    }

    @SuppressWarnings("deprecation")
    static byte[] signingSecret(Context context) throws IOException {
        try {
            PackageManager pm = context.getPackageManager();
            String packageName = context.getPackageName();
            Signature[] signatures;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageInfo info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
                SigningInfo signingInfo = info.signingInfo;
                if (signingInfo == null) {
                    throw new IOException("No signing information");
                }
                signatures = signingInfo.getApkContentsSigners();
            } else {
                PackageInfo info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
                signatures = info.signatures;
            }
            if (signatures == null || signatures.length == 0) {
                throw new IOException("No signing certificate");
            }
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return sha256.digest(signatures[0].toByteArray());
        } catch (PackageManager.NameNotFoundException | NoSuchAlgorithmException e) {
            throw new IOException("Could not read the app signature", e);
        }
    }

    static byte[] hmac(byte[] secret, byte[] nonce) throws IOException {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(nonce);
        } catch (GeneralSecurityException e) {
            throw new IOException("Could not authenticate the local transfer", e);
        }
    }
}

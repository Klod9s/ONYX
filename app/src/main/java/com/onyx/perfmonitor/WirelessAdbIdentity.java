package com.onyx.perfmonitor;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Date;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Production Wireless ADB identity store: app-private, excluded from backup, authenticated encryption. */
final class WirelessAdbIdentity {
    private static final String ALIAS = "onyx.wadb.identity.aes.v1";
    private static final int VERSION = 1;
    private static final int MAX_BLOB = 16384;
    final PrivateKey privateKey;
    final X509Certificate certificate;

    private WirelessAdbIdentity(PrivateKey privateKey, X509Certificate certificate) {
        this.privateKey = privateKey;
        this.certificate = certificate;
    }

    static synchronized WirelessAdbIdentity loadOrCreate(Context context) throws Exception {
        return load(context, true);
    }

    static synchronized WirelessAdbIdentity loadExisting(Context context) throws Exception {
        return load(context, false);
    }

    /** Caller holds the exclusive identity-reset lease. No automatic rotation. */
    static synchronized void reset(Context context) throws Exception {
        // libadb-android 3.1.1 caches the first client identity in a static
        // SSLContext (upstream issue #32). Reset only under the exclusive
        // identity lease, before deleting credentials, so no connection can
        // observe a partially rotated identity. Fail closed if the pinned
        // library's cache layout changes.
        clearLibraryTlsContext();
        File base = new File(context.getNoBackupFilesDir(), "wadb-identity-v1.bin");
        AtomicFile file = new AtomicFile(base);
        file.delete();
        if (base.exists() || new File(base.getPath() + ".bak").exists()
                || new File(base.getPath() + ".new").exists())
            throw new IOException("Cannot remove old pairing identity");
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) store.deleteEntry(ALIAS);
        if (store.containsAlias(ALIAS)) throw new IOException("Cannot remove old identity key");
    }

    private static void clearLibraryTlsContext() throws IOException {
        try {
            Class<?> ssl = Class.forName("io.github.muntashirakon.adb.SslUtils");
            java.lang.reflect.Field cache = ssl.getDeclaredField("sslContext");
            if (cache.getType() != javax.net.ssl.SSLContext.class
                    || !java.lang.reflect.Modifier.isStatic(cache.getModifiers()))
                throw new IOException("Unexpected libadb TLS cache layout");
            cache.setAccessible(true);
            cache.set(null, null);
            if (cache.get(null) != null) throw new IOException("TLS cache not cleared");
            android.util.Log.i("OnyxWadbPair", "Library TLS identity cache cleared");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            throw new IOException("Cannot clear libadb TLS identity cache", failure);
        }
    }

    private static WirelessAdbIdentity load(Context context, boolean allowCreate) throws Exception {
        AtomicFile file = new AtomicFile(new File(context.getNoBackupFilesDir(), "wadb-identity-v1.bin"));
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        DataInputStream existing;
        try {
            existing = new DataInputStream(file.openRead());
        } catch (FileNotFoundException missing) {
            if (!allowCreate) throw new IOException("Existing pairing identity unavailable", missing);
            // Do not silently rotate an existing identity if the file is unreadable.
            if (file.getBaseFile().exists()) throw missing;
            SecretKey key = (SecretKey) store.getKey(ALIAS, null);
            if (key == null) {
                KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256).build());
                key = generator.generateKey();
            }
            WirelessAdbIdentity identity = generate();
            save(file, key, identity);
            return identity;
        }
        try (DataInputStream in = existing) {
            if (in.readInt() != VERSION) throw new IOException("Unknown identity format");
            byte[] iv = readBlob(in, 32);
            if (iv.length != 12) throw new IOException("Invalid identity IV");
            byte[] encrypted = readBlob(in, MAX_BLOB);
            if (in.read() != -1) throw new IOException("Trailing identity data");
            SecretKey key = (SecretKey) store.getKey(ALIAS, null);
            if (key == null) throw new IOException("Identity encryption key missing");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] plaintext = cipher.doFinal(encrypted);
            try (DataInputStream data = new DataInputStream(new ByteArrayInputStream(plaintext))) {
                byte[] encodedKey = readBlob(data, MAX_BLOB);
                try {
                    PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(encodedKey));
                    X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                            .generateCertificate(new ByteArrayInputStream(readBlob(data, MAX_BLOB)));
                    if (data.read() != -1) throw new IOException("Trailing decrypted identity data");
                    if (!((RSAPrivateKey) privateKey).getModulus().equals(((RSAPublicKey) cert.getPublicKey()).getModulus()))
                        throw new IOException("Identity key mismatch");
                    cert.verify(cert.getPublicKey());
                    return new WirelessAdbIdentity(privateKey, cert);
                } finally {
                    Arrays.fill(encodedKey, (byte) 0);
                }
            } finally {
                Arrays.fill(plaintext, (byte) 0);
            }
        }
    }

    private static WirelessAdbIdentity generate() throws Exception {
        SecureRandom random = new SecureRandom();
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048, random);
        KeyPair keys = generator.generateKeyPair();
        X500Name subject = new X500Name("CN=ONYX Wireless ADB");
        long now = System.currentTimeMillis();
        X509Certificate certificate = new JcaX509CertificateConverter().getCertificate(
                new JcaX509v3CertificateBuilder(subject, new BigInteger(128, random).setBit(127),
                        new Date(now - 60000), new Date(now + 3650L * 86400000L),
                        subject, keys.getPublic()).build(
                        new JcaContentSignerBuilder("SHA256withRSA").build(keys.getPrivate())));
        return new WirelessAdbIdentity(keys.getPrivate(), certificate);
    }

    private static void save(AtomicFile file, SecretKey key, WirelessAdbIdentity identity) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] encodedKey = identity.privateKey.getEncoded();
        try (DataOutputStream data = new DataOutputStream(bytes)) {
            writeBlob(data, encodedKey);
            writeBlob(data, identity.certificate.getEncoded());
        } finally {
            Arrays.fill(encodedKey, (byte) 0);
        }
        byte[] plaintext = bytes.toByteArray();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] encrypted;
        try { encrypted = cipher.doFinal(plaintext); }
        finally { Arrays.fill(plaintext, (byte) 0); }
        FileOutputStream output = file.startWrite();
        try {
            DataOutputStream data = new DataOutputStream(output);
            data.writeInt(VERSION);
            writeBlob(data, cipher.getIV());
            writeBlob(data, encrypted);
            data.flush();
            file.finishWrite(output);
        } catch (Exception e) {
            file.failWrite(output);
            throw e;
        }
    }

    private static byte[] readBlob(DataInputStream in, int max) throws IOException {
        int length = in.readInt();
        if (length <= 0 || length > max) throw new IOException("Invalid identity blob length");
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return bytes;
    }

    private static void writeBlob(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }
}

package ru.lectures.bridge;

import android.content.Context;
import android.security.keystore.*;
import java.io.*;
import java.nio.file.Files;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import javax.net.ssl.*;

// Pair once over ADB by exchanging public certificates. Private keys never leave Android.
final class Identity {
    private static final String ALIAS = "lectures-tls-v2";
    static boolean reader() { return android.os.Build.MODEL.equalsIgnoreCase("NoteAir3C"); }

    static synchronized SSLContext open(Context ctx) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            gen.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                // Conscrypt hashes the handshake before it asks the Keystore to sign it.
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .build());
            gen.generateKeyPair();
        }
        byte[] mine = store.getCertificate(ALIAS).getEncoded();
        File root = ctx.getExternalFilesDir(null);
        if (root == null) throw new IOException("Хранилище недоступно");
        Files.write(new File(root, "device.cer").toPath(), mine);
        File peerFile = new File(ctx.getFilesDir(), "peer-v2.cer");
        File staged = new File(root, "pair.cer");
        if (!peerFile.exists()) {
            if (!staged.isFile() || staged.length() > 4096) return null;
            byte[] incoming = Files.readAllBytes(staged.toPath());
            X509Certificate cert = (X509Certificate)java.security.cert.CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(incoming));
            cert.checkValidity();
            if (MessageDigest.isEqual(cert.getEncoded(), mine)) throw new CertificateException("Повтор устройства");
            File tmp = new File(ctx.getFilesDir(), "peer.new");
            Files.write(tmp.toPath(), cert.getEncoded());
            if (!tmp.renameTo(peerFile)) throw new IOException("Сопряжение");
            staged.delete();
        }
        byte[] pin = Files.readAllBytes(peerFile.toPath());
        PrivateKey key=(PrivateKey)store.getKey(ALIAS,null);
        X509Certificate local=(X509Certificate)store.getCertificate(ALIAS);
        X509KeyManager keys=new X509KeyManager() {
            public String[] getClientAliases(String t,Principal[] p){return "EC".equals(t)?new String[]{ALIAS}:null;}
            public String[] getServerAliases(String t,Principal[] p){return getClientAliases(t,p);}
            public String chooseServerAlias(String t,Principal[] p,java.net.Socket s){return "EC".equals(t)?ALIAS:null;}
            public String chooseClientAlias(String[] t,Principal[] p,java.net.Socket s){
                return java.util.Arrays.asList(t).contains("EC")?ALIAS:null;
            }
            public X509Certificate[] getCertificateChain(String a){return ALIAS.equals(a)?new X509Certificate[]{local}:null;}
            public PrivateKey getPrivateKey(String a){return ALIAS.equals(a)?key:null;}
        };
        X509TrustManager trust = new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            private void check(X509Certificate[] chain) throws CertificateException {
                if (chain == null || chain.length != 1 || !MessageDigest.isEqual(chain[0].getEncoded(), pin))
                    throw new CertificateException("Другое устройство");
                chain[0].checkValidity();
            }
            public void checkClientTrusted(X509Certificate[] c, String type) throws CertificateException { check(c); }
            public void checkServerTrusted(X509Certificate[] c, String type) throws CertificateException { check(c); }
        };
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(new KeyManager[]{keys}, new TrustManager[] {trust}, new SecureRandom());
        return ssl;
    }
}

package com.github.serezhka.jap2lib;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

class FairPlayVideoDecryptor {

    private final byte[] aesKey;
    private final byte[] sharedSecret;
    private final String streamConnectionID;

    private final Cipher aesCtrDecrypt;
    private final byte[] og = new byte[16];

    private int nextDecryptCount;

    FairPlayVideoDecryptor(byte[] aesKey, byte[] sharedSecret, String streamConnectionID) throws Exception {
        this.aesKey = aesKey;
        this.sharedSecret = sharedSecret;
        this.streamConnectionID = streamConnectionID;

        aesCtrDecrypt = Cipher.getInstance("AES/CTR/NoPadding");

        initAesCtrCipher();
    }

    void decrypt(byte[] video) throws Exception {
        decrypt(video, video.length);
    }

    /** Decrypts the first {@code length} bytes in place (the buffer may be larger and reused). */
    void decrypt(byte[] video, int length) throws Exception {
        if (nextDecryptCount > 0) {
            for (int i = 0; i < nextDecryptCount && i < length; i++) {
                video[i] = (byte) (video[i] ^ og[(16 - nextDecryptCount) + i]);
            }
        }

        int encryptlen = ((length - nextDecryptCount) / 16) * 16;
        // In-place update; the former arraycopy of the region onto itself did nothing but cost time
        aesCtrDecrypt.update(video, nextDecryptCount, encryptlen, video, nextDecryptCount);

        int restlen = (length - nextDecryptCount) % 16;
        int reststart = length - restlen;
        nextDecryptCount = 0;
        if (restlen > 0) {
            Arrays.fill(og, (byte) 0);
            System.arraycopy(video, reststart, og, 0, restlen);
            aesCtrDecrypt.update(og, 0, 16, og, 0);
            System.arraycopy(og, 0, video, reststart, restlen);
            nextDecryptCount = 16 - restlen;
        }
    }

    private void initAesCtrCipher() throws Exception {
        MessageDigest sha512Digest = MessageDigest.getInstance("SHA-512");
        sha512Digest.update(aesKey);
        sha512Digest.update(sharedSecret);
        byte[] eaesKey = sha512Digest.digest();

        byte[] skey = ("AirPlayStreamKey" + streamConnectionID).getBytes(StandardCharsets.UTF_8);
        sha512Digest.update(skey);
        sha512Digest.update(eaesKey, 0, 16);
        byte[] hash1 = sha512Digest.digest();

        byte[] siv = ("AirPlayStreamIV" + streamConnectionID).getBytes(StandardCharsets.UTF_8);
        sha512Digest.update(siv);
        sha512Digest.update(eaesKey, 0, 16);
        byte[] hash2 = sha512Digest.digest();

        byte[] decryptAesKey = new byte[16];
        byte[] decryptAesIV = new byte[16];
        System.arraycopy(hash1, 0, decryptAesKey, 0, 16);
        System.arraycopy(hash2, 0, decryptAesIV, 0, 16);

        aesCtrDecrypt.init(Cipher.DECRYPT_MODE, new SecretKeySpec(decryptAesKey, "AES"), new IvParameterSpec(decryptAesIV));
    }
}

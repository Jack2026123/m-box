package com.fongmi.android.tv.music;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 音乐宿主的字节级密码学原语（纯 Java，可单测，不碰 QuickJS）。
 * JS 侧的 crypto-js 兼容层只做 WordArray/编码 bookkeeping，真正的 MD5/AES/SHA256/大整数运算都在这里。
 * 十六进制串统一小写；AES 的 Pkcs7 在 JCE 里对应 PKCS5Padding（两者对 AES 等价）。
 */
public class MusicCrypto {

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private MusicCrypto() {
    }

    public static byte[] hexToBytes(String hex) {
        if (hex == null || hex.isEmpty()) return new byte[0];
        String h = hex.length() % 2 == 1 ? "0" + hex : hex;
        byte[] bytes = new byte[h.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) ((Character.digit(h.charAt(i * 2), 16) << 4) + Character.digit(h.charAt(i * 2 + 1), 16));
        }
        return bytes;
    }

    public static String bytesToHex(byte[] bytes) {
        if (bytes == null) return "";
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            out[i * 2] = HEX[(bytes[i] >> 4) & 0xF];
            out[i * 2 + 1] = HEX[bytes[i] & 0xF];
        }
        return new String(out);
    }

    public static String md5Hex(String dataHex) throws Exception {
        return bytesToHex(MessageDigest.getInstance("MD5").digest(hexToBytes(dataHex)));
    }

    public static String sha256Hex(String dataHex) throws Exception {
        return bytesToHex(MessageDigest.getInstance("SHA-256").digest(hexToBytes(dataHex)));
    }

    public static String hmacSha256Hex(String keyHex, String dataHex) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(hexToBytes(keyHex), "HmacSHA256"));
        return bytesToHex(mac.doFinal(hexToBytes(dataHex)));
    }

    public static String randomHex(int bytes) {
        byte[] out = new byte[bytes];
        new SecureRandom().nextBytes(out);
        return bytesToHex(out);
    }

    /**
     * AES 加解密。
     *
     * @param mode    ECB 或 CBC
     * @param encrypt true=加密，false=解密
     * @param keyHex  原始密钥字节（WordArray 密钥直接用；字符串密钥先由 JS 侧经 EVP_BytesToKey 派生再传进来）
     * @param ivHex   CBC 的 IV；ECB 忽略（可为空）
     * @param dataHex 待处理数据
     * @param padding Pkcs7 或 NoPadding
     */
    public static String aesHex(String mode, boolean encrypt, String keyHex, String ivHex, String dataHex, String padding) throws Exception {
        String transformation = "AES/" + ("CBC".equalsIgnoreCase(mode) ? "CBC" : "ECB") + "/" + ("NoPadding".equalsIgnoreCase(padding) ? "NoPadding" : "PKCS5Padding");
        Cipher cipher = Cipher.getInstance(transformation);
        SecretKeySpec key = new SecretKeySpec(hexToBytes(keyHex), "AES");
        if ("CBC".equalsIgnoreCase(mode)) {
            cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, key, new IvParameterSpec(hexToBytes(ivHex)));
        } else {
            cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, key);
        }
        return bytesToHex(cipher.doFinal(hexToBytes(dataHex)));
    }

    /**
     * OpenSSL EVP_BytesToKey（MD5 迭代，crypto-js 字符串密钥的派生方式）。
     * 返回 keyHex + ivHex（拼接后按 keyLen/ivLen 切分由调用方处理）；salt 为 8 字节十六进制，可为空（无盐派生）。
     */
    public static String[] evpBytesToKey(String passwordHex, int keyLen, int ivLen, String saltHex) throws Exception {
        byte[] password = hexToBytes(passwordHex);
        byte[] salt = saltHex == null ? new byte[0] : hexToBytes(saltHex);
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        byte[] derived = new byte[0];
        byte[] prev = new byte[0];
        while (derived.length < keyLen + ivLen) {
            md5.reset();
            md5.update(prev);
            md5.update(password);
            md5.update(salt);
            prev = md5.digest();
            byte[] next = new byte[derived.length + prev.length];
            System.arraycopy(derived, 0, next, 0, derived.length);
            System.arraycopy(prev, 0, next, derived.length, prev.length);
            derived = next;
        }
        byte[] key = new byte[keyLen];
        byte[] iv = new byte[ivLen];
        System.arraycopy(derived, 0, key, 0, keyLen);
        System.arraycopy(derived, keyLen, iv, 0, ivLen);
        return new String[]{bytesToHex(key), bytesToHex(iv)};
    }

    /** 大整数：value 按 base 进制解析 → 十进制串（JS 侧 big-integer 构造时用）。 */
    public static String bigintFromBase(String value, int base) {
        if (value == null || value.isEmpty()) return "0";
        return new BigInteger(value.trim(), base).toString(10);
    }

    /** 大整数：十进制串 → radix 进制串（toString(radix) 用）。 */
    public static String bigintToBase(String decValue, int radix) {
        if (decValue == null || decValue.isEmpty()) return "0";
        return new BigInteger(decValue.trim(), 10).toString(radix);
    }

    /** 大整数 modPow：a^e mod m（十进制串输入输出）。 */
    public static String bigintModPow(String aDec, String eDec, String mDec) {
        return new BigInteger(aDec.trim()).modPow(new BigInteger(eDec.trim()), new BigInteger(mDec.trim())).toString(10);
    }
}

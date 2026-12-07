package com.prism.aml.module.etl;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

public final class ChainIdentifiers {

    private static final String BASE58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    private static final String BECH32 = "qpzry9x8gf2tvdw0s3jn54khce6mua7l";
    private static final int[] BECH32_GENERATORS = {0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3};
    private static final Pattern EVM_ADDRESS = Pattern.compile("0[xX][a-fA-F0-9]{40}");
    private static final Pattern TRON_HEX_ADDRESS = Pattern.compile("41[a-fA-F0-9]{40}");
    private static final Pattern HASH = Pattern.compile("(?:0[xX])?[a-fA-F0-9]{64}");

    private ChainIdentifiers() {
    }

    public static String address(String chain, String value) {
        return switch (chain) {
            case "ETH", "BSC" -> {
                require(EVM_ADDRESS.matcher(value).matches(), "EVM 地址应为 0x 加 40 位十六进制");
                yield value.toLowerCase(Locale.ROOT);
            }
            case "TRON" -> {
                if (TRON_HEX_ADDRESS.matcher(value).matches()) {
                    yield encodeBase58Check(java.util.HexFormat.of().parseHex(value));
                }
                require(value.startsWith("T") && validBase58(value, 0x41, -1), "无效的 TRON 地址");
                yield value;
            }
            case "BTC" -> {
                boolean segwit = value.regionMatches(true, 0, "bc1", 0, 3);
                require(segwit ? validSegwit(value) : validBase58(value, 0, 5), "无效的 BTC 地址");
                yield segwit ? value.toLowerCase(Locale.ROOT) : value;
            }
            default -> throw new IllegalArgumentException("不支持的链类型");
        };
    }

    public static String lookupAddress(String value) {
        String address = value.strip();
        if (TRON_HEX_ADDRESS.matcher(address).matches()) {
            return address("TRON", address);
        }
        if (EVM_ADDRESS.matcher(address).matches() || address.regionMatches(true, 0, "bc1", 0, 3)) {
            return address.toLowerCase(Locale.ROOT);
        }
        return address;
    }

    public static String hash(String value) {
        require(HASH.matcher(value).matches(), "txHash 应为 64 位十六进制，可带 0x 前缀");
        return "0x" + (value.length() == 66 ? value.substring(2) : value).toLowerCase(Locale.ROOT);
    }

    public static String hashPrefix(String value) {
        if (value.matches("(?i)(?:0x)?[0-9a-f]{1,64}")) {
            return value.regionMatches(true, 0, "0x", 0, 2)
                    ? value.toLowerCase(Locale.ROOT) : "0x" + value.toLowerCase(Locale.ROOT);
        }
        return value;
    }

    private static boolean validBase58(String input, int version, int otherVersion) {
        if (input.length() < 25 || input.length() > 35) {
            return false;
        }
        BigInteger number = BigInteger.ZERO;
        BigInteger radix = BigInteger.valueOf(58);
        for (int i = 0; i < input.length(); i++) {
            int digit = BASE58.indexOf(input.charAt(i));
            if (digit < 0) {
                return false;
            }
            number = number.multiply(radix).add(BigInteger.valueOf(digit));
        }
        byte[] encoded = number.toByteArray();
        int start = encoded[0] == 0 ? 1 : 0;
        int leading = 0;
        while (leading < input.length() && input.charAt(leading) == '1') {
            leading++;
        }
        if (encoded.length - start + leading != 25) {
            return false;
        }
        byte[] decoded = new byte[25];
        System.arraycopy(encoded, start, decoded, leading, encoded.length - start);
        int prefix = Byte.toUnsignedInt(decoded[0]);
        byte[] checksum = checksum(Arrays.copyOf(decoded, 21));
        return (prefix == version || prefix == otherVersion)
                && Arrays.equals(decoded, 21, 25, checksum, 0, 4);
    }

    private static String encodeBase58Check(byte[] payload) {
        byte[] bytes = Arrays.copyOf(payload, payload.length + 4);
        System.arraycopy(checksum(payload), 0, bytes, payload.length, 4);
        BigInteger value = new BigInteger(1, bytes);
        BigInteger radix = BigInteger.valueOf(58);
        StringBuilder output = new StringBuilder();
        while (value.signum() > 0) {
            BigInteger[] division = value.divideAndRemainder(radix);
            output.append(BASE58.charAt(division[1].intValue()));
            value = division[0];
        }
        return output.reverse().toString();
    }

    private static byte[] checksum(byte[] value) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return sha256.digest(sha256.digest(value));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static boolean validSegwit(String input) {
        if (input.length() < 14 || input.length() > 90) {
            return false;
        }
        String value = input.toLowerCase(Locale.ROOT);
        if (!input.equals(value) && !input.equals(input.toUpperCase(Locale.ROOT))) {
            return false;
        }
        int checksum = 1;
        for (int part : new int[]{'b' >> 5, 'c' >> 5, 0, 'b' & 31, 'c' & 31}) {
            checksum = polymod(checksum, part);
        }
        int version = BECH32.indexOf(value.charAt(3));
        if (version < 0 || version > 16) {
            return false;
        }
        int lastProgramDigit = value.length() - 7;
        int programBits = (lastProgramDigit - 3) * 5;
        int programBytes = programBits / 8;
        int paddingBits = programBits % 8;
        for (int i = 3; i < value.length(); i++) {
            int part = BECH32.indexOf(value.charAt(i));
            if (part < 0 || (i == lastProgramDigit && (part & ((1 << paddingBits) - 1)) != 0)) {
                return false;
            }
            checksum = polymod(checksum, part);
        }
        return programBytes >= 2 && programBytes <= 40 && paddingBits < 5
                && (version == 0 ? checksum == 1 && (programBytes == 20 || programBytes == 32)
                : checksum == 0x2bc830a3);
    }

    private static int polymod(int checksum, int value) {
        int top = checksum >>> 25;
        int next = ((checksum & 0x1ffffff) << 5) ^ value;
        for (int i = 0; i < BECH32_GENERATORS.length; i++) {
            if (((top >>> i) & 1) == 1) {
                next ^= BECH32_GENERATORS[i];
            }
        }
        return next;
    }

    private static void require(boolean condition, String reason) {
        if (!condition) {
            throw new IllegalArgumentException(reason);
        }
    }
}

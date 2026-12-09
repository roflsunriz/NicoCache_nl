package dareka.internal;

import java.net.InetAddress;
import java.net.Socket;

/**
 * `allowFrom` 設定に基づいてクライアントの接続元 IP アドレスを判定する内部ポリシー。
 */
public final class ClientAccessPolicy {
    private ClientAccessPolicy() {
    }

    /**
     * 指定されたソケットが現在の {@code allowFrom} システムプロパティで許可されているか判定する。
     */
    public static boolean isAllowed(Socket socket) {
        return socket != null && isAllowed(socket.getInetAddress());
    }

    /**
     * 指定されたアドレスが現在の {@code allowFrom} システムプロパティで許可されているか判定する。
     */
    public static boolean isAllowed(InetAddress address) {
        return isAllowed(address, System.getProperty("allowFrom", "local"));
    }

    /**
     * 指定されたアドレスが {@code allowFrom} 設定値で許可されているか判定する。
     */
    public static boolean isAllowed(InetAddress address, String allowFrom) {
        if (address == null) {
            return false;
        }
        if (address.isLoopbackAddress()) {
            return true;
        }
        if (allowFrom == null) {
            return false;
        }
        byte[] ip = address.getAddress();
        if (ip == null) {
            return false;
        }
        return isAllowedAddressBytes(ip, allowFrom);
    }

    /**
     * 非ループバックの IP バイト列が {@code allowFrom} 設定値で許可されているか判定する。
     */
    public static boolean isAllowedAddressBytes(byte[] ip, String allowFrom) {
        if (ip == null || allowFrom == null) {
            return false;
        }
        switch (allowFrom) {
        case "all":
            return true;
        case "lan":
        case "lanC":
            return ip.length == 4 && ip[0] == (byte) 192 && ip[1] == (byte) 168;
        case "lanB":
            return ip.length == 4 && ip[0] == (byte) 172 && 16 <= ip[1] && ip[1] < 32;
        case "lanA":
            return ip.length == 4 && ip[0] == 10;
        case "local":
        default:
            return false;
        }
    }
}

package dareka.processor;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.Iterator;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dareka.common.CloseUtil;
import dareka.common.Config;
import dareka.common.HttpIOException;

/**
 * Resource which is retrieved from a TCP/IP connection.
 *
 * <p>
 * This class cannot handle onTransferXXX events.
 *
 */
public class HostportResource extends Resource {
    private static final Pattern HOSTPORT_PATTERN =
        Pattern.compile("^([^:]+):(\\d+)$");

    private InetSocketAddress host;

    private volatile Selector processingSelector;

    public HostportResource(String resource) throws HttpIOException {
        Matcher m = HOSTPORT_PATTERN.matcher(resource);
        if (!m.find()) {
            throw new HttpIOException("invalid hostport: " + resource);
        }

        host = new InetSocketAddress(m.group(1), Integer.parseInt(m.group(2)));
    }

    @Override
    public boolean transferTo(Socket receiver, HttpRequestHeader requestHeader,
            Config config) throws IOException {
        if (isSinkholeAddress()) {
            HttpResponseHeader responseHeader = new HttpResponseHeader(
                "HTTP/1.1 503 Service Unavailable\r\n"
                + "Content-Length: 0\r\n"
                + "Connection: close\r\n\r\n");
            execSendingHeaderSequence(
                receiver.getOutputStream(), responseHeader);
            return false;
        };

        // Socket#isClosed()
        // Socket#isInputShutdown()
        // Socket#isOutputShutdown()
        // のいずれでも終了を検知できないので
        // 回避のために非ブロックI/Oを使って実装する
        SocketChannel sc = getServerChannelForConnect();

        try {
            handleConnectOnChannel(sc, receiver.getChannel());
        } finally {
            CloseUtil.close(sc);
        }

        return false;
    }

    private boolean isSinkholeAddress() {
        return !host.isUnresolved() && host.getAddress().isAnyLocalAddress();
    }

    @Override
    public void stopTransfer() {
        super.stopTransfer();
        CloseUtil.close(processingSelector);
    }

    /* (非 Javadoc)
     * @see dareka.processor.Resource#doSetMandatoryHeader(dareka.processor.HttpResponseHeader)
     */
    @Override
    protected void doSetMandatoryResponseHeader(
            HttpResponseHeader responseHeader) {
        responseHeader.setMessageHeader(HttpHeader.CONNECTION,
                HttpHeader.CONNECTION_CLOSE);
    }

    /**
     * 接続するアウトバウンド側のChannelを取得する。
     * 設定によってProxyを経由する。
     *
     * @return 接続したアウトバウンド側のチャネル。
     * @throws IOException
     */
    private SocketChannel getServerChannelForConnect() throws IOException {
        SocketChannel sc = SocketChannel.open();
        try { // ensure sc.close() in case of error.
            String proxyHost = System.getProperty("proxyHost");
            int proxyPort = Integer.getInteger("proxyPort");

            // [nl] SSLセカンダリプロキシの選択
            if (!Boolean.getBoolean("proxySSL") || proxyHost.equals("")) {
                sc.connect(host);
            } else {
                Socket proxy = sc.socket();
                proxy.connect(new InetSocketAddress(proxyHost, proxyPort));

                HttpRequestHeader requestHeader =
                    new HttpRequestHeader("CONNECT " + host.getHostName() + ":"
                            + host.getPort() + " HTTP/1.1\r\n\r\n");
                requestHeader.setMessageHeader(HttpHeader.CONNECTION,
                        HttpHeader.CONNECTION_CLOSE);
                HttpUtil.sendHeader(proxy, requestHeader);

                HttpResponseHeader responseHeader =
                    new HttpResponseHeader(proxy.getInputStream());

                if (responseHeader.getStatusCode() != 200) {
                    throw new HttpIOException("failed to connect: "
                            + responseHeader.toString());
                }
            }
        } catch (IOException | RuntimeException e) {
            CloseUtil.close(sc);
            throw e;
        }

        return sc;
    }

    /**
     * CONNECT処理。Channelのcloseを見やすくするために分割。
     *
     * @param sc
     * @param bc
     * @throws IOException
     */
    private void handleConnectOnChannel(SocketChannel sc, SocketChannel bc)
    throws IOException {
        HttpResponseHeader responseHeader =
            new HttpResponseHeader(
            "HTTP/1.1 200 Connection established\r\n\r\n");

        execSendingHeaderSequence(bc.socket().getOutputStream(), responseHeader);

        sc.configureBlocking(false);
        bc.configureBlocking(false);

        processingSelector = Selector.open();
        try {
            if (isStopped()) {
                // これ以降にprocessingSelectorをopen()してはいけない。
                return;
            }

            SelectionKey scKey =
                sc.register(processingSelector, SelectionKey.OP_READ);
            SelectionKey bcKey =
                bc.register(processingSelector, SelectionKey.OP_READ);
            TunnelPeer scPeer = new TunnelPeer(bc, bcKey, ByteBuffer.allocate(BUF_SIZE));
            TunnelPeer bcPeer = new TunnelPeer(sc, scKey, ByteBuffer.allocate(BUF_SIZE));
            scKey.attach(scPeer);
            bcKey.attach(bcPeer);

            handleConnectOnSelector(processingSelector);
        } finally {
            CloseUtil.close(processingSelector);
            processingSelector = null;
        }
    }

    private static final class TunnelPeer {
        final SocketChannel targetChannel;
        final SelectionKey targetKey;
        final ByteBuffer outBuf;
        boolean targetShutdownPending = false;

        TunnelPeer(SocketChannel targetChannel, SelectionKey targetKey, ByteBuffer outBuf) {
            this.targetChannel = targetChannel;
            this.targetKey = targetKey;
            this.outBuf = outBuf;
            this.outBuf.limit(0);
        }
    }

    /**
     * CONNECT処理。Selectorのcloseを見やすくするために分割。
     * バックプレッシャー発生時は OP_READ を一時停止して OP_WRITE 待機へ遷移し、
     * ノンブロッキング write() のビジースピンと双方向デッドロックを防ぐ。
     *
     * @param sel
     * @throws IOException
     */
    private void handleConnectOnSelector(Selector sel) throws IOException {
        int timeout = Integer.getInteger("readTimeout");
        boolean keyCancelled = false;

        while (true) {
            if (keyCancelled) {
                sel.selectNow();
                keyCancelled = false;
            }
            if (sel.keys().isEmpty()) {
                break;
            }
            int selected = sel.select(timeout);
            Set<SelectionKey> selKeys = sel.selectedKeys();
            if (selected == 0 && selKeys.isEmpty()) {
                // timeout
                break;
            }

            // for (SelectionKey key : selKeys)をするとなぜか
            // ConcurrentModificationExceptionになることがある
            for (Iterator<SelectionKey> ite = selKeys.iterator(); ite.hasNext();) {
                SelectionKey key = ite.next();
                ite.remove();
                if (!key.isValid()) {
                    continue;
                }

                SocketChannel ch = (SocketChannel) key.channel();
                TunnelPeer peer = (TunnelPeer) key.attachment();

                if (key.isWritable()) {
                    // peer.targetKey 側の outBuf が自分(ch)宛の未送信データ
                    TunnelPeer sourcePeer = (TunnelPeer) peer.targetKey.attachment();
                    ByteBuffer pending = sourcePeer.outBuf;
                    if (pending.hasRemaining()) {
                        ch.write(pending);
                    }
                    if (!pending.hasRemaining()) {
                        // 全送信完了: OP_WRITE を解除し、送信元の OP_READ を再開
                        key.interestOps(key.interestOps() & ~SelectionKey.OP_WRITE);
                        if (sourcePeer.targetShutdownPending) {
                            sourcePeer.targetShutdownPending = false;
                            try {
                                ch.socket().shutdownOutput();
                            } catch (IOException ignored) {
                            }
                        } else if (peer.targetKey.isValid()) {
                            peer.targetKey.interestOps(
                                    peer.targetKey.interestOps() | SelectionKey.OP_READ);
                        }
                    }
                }

                if (key.isValid() && key.isReadable()) {
                    ByteBuffer outBuf = peer.outBuf;
                    outBuf.clear();
                    int len;
                    try {
                        len = ch.read(outBuf);
                    } catch (IOException e) {
                        len = -1;
                    }

                    if (len == -1) {
                        key.cancel();
                        keyCancelled = true;
                        if (outBuf.hasRemaining() && outBuf.limit() > 0) {
                            // unreachable since clear() was called before read
                        }
                        outBuf.limit(0);
                        try {
                            peer.targetChannel.socket().shutdownOutput();
                        } catch (IOException ignored) {
                        }
                    } else if (len > 0) {
                        outBuf.flip();
                        peer.targetChannel.write(outBuf);
                        if (outBuf.hasRemaining()) {
                            // バックプレッシャー: OP_READ を停止して OP_WRITE 待機
                            key.interestOps(key.interestOps() & ~SelectionKey.OP_READ);
                            if (peer.targetKey.isValid()) {
                                peer.targetKey.interestOps(
                                        peer.targetKey.interestOps() | SelectionKey.OP_WRITE);
                            }
                        }
                    }
                }
            }
        }
    }

}

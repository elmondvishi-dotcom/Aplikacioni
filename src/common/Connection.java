package common;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Wraps a TCP socket and speaks the line protocol: one JSON message per line (UTF-8).
 *
 * send() is synchronized because several threads (e.g. the heartbeat thread and a
 * routing thread) may write to the same socket; without the lock two messages could
 * be interleaved and corrupt each other. Reading is done by one thread only.
 */
public final class Connection implements Closeable {

    private final Socket socket;
    private final BufferedReader reader;
    private final PrintWriter writer;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public Connection(Socket socket) throws IOException {
        this.socket = socket;
        socket.setTcpNoDelay(true);   // send small messages immediately
        socket.setKeepAlive(true);
        this.reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        this.writer = new PrintWriter(new BufferedWriter(
                new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8)));
    }

    /** Blocks until a line arrives. Returns null when the other side closed the connection. */
    public String readLine() throws IOException {
        return reader.readLine();
    }

    /** Sends one message. Returns false (never throws) if the connection is broken. */
    public boolean send(Message message) {
        return sendLine(message.toJson());
    }

    public synchronized boolean sendLine(String line) {
        if (closed.get()) return false;
        writer.print(line);
        writer.print('\n');
        writer.flush();
        return !writer.checkError(); // PrintWriter hides IOExceptions; checkError reveals them
    }

    /** A read that waits longer than this throws SocketTimeoutException (0 = wait forever). */
    public void setReadTimeout(int millis) throws SocketException {
        socket.setSoTimeout(millis);
    }

    public String remoteIp() {
        InetAddress a = socket.getInetAddress();
        return a == null ? "?" : a.getHostAddress();
    }

    public int remotePort() { return socket.getPort(); }

    public String localIp() {
        InetAddress a = socket.getLocalAddress();
        return a == null ? "?" : a.getHostAddress();
    }

    public int localPort() { return socket.getLocalPort(); }

    public boolean isClosed() { return closed.get() || socket.isClosed(); }

    /** Closes the socket. Safe to call many times and from any thread. */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            try {
                socket.close(); // also unblocks a thread waiting in readLine()
            } catch (IOException ignored) {
                // nothing useful to do
            }
        }
    }
}

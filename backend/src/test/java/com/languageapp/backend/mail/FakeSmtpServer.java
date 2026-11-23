package com.languageapp.backend.mail;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Local test sink only: never forwards mail, authenticates against a provider, or uses deployment credentials.
 */
public final class FakeSmtpServer implements AutoCloseable {
    private final ServerSocket server;
    private final ExecutorService workers = Executors.newFixedThreadPool(4, task -> {
        var t = new Thread(task, "smtp-fixture-worker");
        t.setDaemon(true);
        return t;
    });
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final Thread acceptor;
    private volatile boolean closed;
    public final List<String> attempts = new CopyOnWriteArrayList<>(), accepted = new CopyOnWriteArrayList<>();
    public final AtomicInteger nextDataStatus = new AtomicInteger(250);
    public final AtomicBoolean rejectRecipient = new AtomicBoolean(), loseAckOnce = new AtomicBoolean();

    public FakeSmtpServer() throws IOException {
        server = new ServerSocket(0, 32, InetAddress.getLoopbackAddress());
        acceptor = new Thread(() -> {
            while (!closed) try {
                Socket socket = server.accept();
                socket.setTcpNoDelay(true);
                sockets.add(socket);
                workers.execute(() -> serve(socket));
            } catch (IOException | RejectedExecutionException unavailable) {
                if (!closed) throw new RuntimeException(unavailable);
            }
        }, "smtp-fixture-accept");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public int port() {
        return server.getLocalPort();
    }

    private void line(BufferedWriter writer, String line) throws IOException {
        writer.write(line + "\r\n");
        writer.flush();
    }

    private void serve(Socket socket) {
        try (socket; var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                StandardCharsets.ISO_8859_1)); var writer = new BufferedWriter(
                new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.ISO_8859_1))) {
            line(writer, "220 local-fixture ESMTP");
            String command;
            while ((command = reader.readLine()) != null) {
                String upper = command.toUpperCase(Locale.ROOT);
                if (upper.startsWith("EHLO") || upper.startsWith("HELO")) {
                    line(writer, "250-local-fixture");
                    line(writer, "250 8BITMIME");
                } else if (upper.startsWith("RCPT"))
                    line(writer, rejectRecipient.get() ? "550 recipient rejected" : "250 recipient ok");
                else if (upper.equals("DATA")) {
                    line(writer, "354 end with dot");
                    StringBuilder body = new StringBuilder();
                    String part;
                    while ((part = reader.readLine()) != null && !part.equals(".")) {
                        body.append(part.startsWith("..") ? part.substring(1) : part).append("\r\n");
                        if (body.length() > 262144) throw new IOException("Fixture message bound exceeded");
                    }
                    if (part == null) return;
                    String message = body.toString();
                    attempts.add(message);
                    int status = nextDataStatus.getAndSet(250);
                    if (status == 250) {
                        accepted.add(message);
                        if (loseAckOnce.getAndSet(false)) return;
                    }
                    line(writer, status + " fixture result");
                } else if (upper.equals("QUIT")) {
                    line(writer, "221 bye");
                    return;
                } else line(writer, "250 ok");
            }
        } catch (
                IOException ignored) {/* A fixture deliberately drops acknowledgement or is shutting down. */} finally {
            sockets.remove(socket);
        }
    }

    @Override
    public void close() throws IOException {
        closed = true;
        server.close();
        try {
            acceptor.join(1000);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        for (Socket socket : sockets)
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        workers.shutdownNow();
    }
}

package app.shop.local;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A PostgreSQL that belongs to this folder. If it still runs from last time, it is used again. */
final class LocalPostgres implements AutoCloseable {

    static final String USER = "postgres";
    private static final String NOTE = "postmaster.pid";
    private static final Logger log = LoggerFactory.getLogger(LocalPostgres.class);

    private final int port;
    private final Closeable end;

    private LocalPostgres(int port, Closeable end) {
        this.port = port;
        this.end = end;
    }

    static LocalPostgres start(LocalProperties p) throws IOException {
        var folder = p.path();
        var builder = EmbeddedPostgres.builder()
                .setOverrideWorkingDirectory(Files.createDirectories(folder.resolve("postgres")).toFile())
                .setPGStartupWait(Duration.ofSeconds(60))
                .setServerConfig("shared_buffers", "32MB")
                .setServerConfig("max_connections", "30");
        if (p.databasePort() == 0) {
            var fresh = builder.start();
            return new LocalPostgres(fresh.getPort(), fresh);
        }
        var data = folder.resolve("database");
        if (runsAlready(p.databasePort(), data)) {
            log.info("The local PostgreSQL still runs on port {}, using it", p.databasePort());
            return new LocalPostgres(p.databasePort(), () -> stop(data));
        }
        forgetDeadServer(data);
        builder.setDataDirectory(Files.createDirectories(data)).setCleanDataDirectory(false)
                .setServerConfig("logging_collector", "on")
                .setServerConfig("log_filename", "day-%a.log")
                .setServerConfig("log_truncate_on_rotation", "on");
        if (free(p.databasePort())) {
            builder.setPort(p.databasePort());
        }
        var started = builder.start();
        return new LocalPostgres(started.getPort(), started);
    }

    String url() {
        return url(port);
    }

    @Override
    public void close() throws IOException {
        end.close();
    }

    private static String url(int port) {
        return "jdbc:postgresql://127.0.0.1:" + port + "/postgres";
    }

    private static boolean runsAlready(int port, Path data) {
        if (free(port)) {
            return false;
        }
        try (var c = DriverManager.getConnection(url(port) + "?connectTimeout=3&socketTimeout=5", USER, "");
                var s = c.createStatement(); var r = s.executeQuery("show data_directory")) {
            return r.next() && Files.isSameFile(Path.of(r.getString(1)), data);
        } catch (SQLException | IOException e) {
            return false;
        }
    }

    /** After a crash the note "I am running" stays behind and would stop the next start. */
    private static void forgetDeadServer(Path data) throws IOException {
        if (program(data).isEmpty()) {
            Files.deleteIfExists(data.resolve(NOTE));
        }
    }

    /** Ends a PostgreSQL that an earlier start of the shop has left behind. */
    private static void stop(Path data) throws IOException {
        var program = program(data);
        if (program.isEmpty()) {
            return;
        }
        var tool = program.get().resolveSibling(program.get().getFileName().toString().replace("postgres", "pg_ctl"));
        try {
            new ProcessBuilder(tool.toString(), "stop", "-D", data.toString(), "-m", "fast", "-w")
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The PostgreSQL program that keeps this folder open, if there is one. */
    private static Optional<Path> program(Path data) throws IOException {
        var note = data.resolve(NOTE);
        if (!Files.exists(note)) {
            return Optional.empty();
        }
        long pid = Long.parseLong(Files.readAllLines(note).getFirst().strip());
        return ProcessHandle.of(pid).flatMap(h -> h.info().command()).filter(c -> c.contains("postgres")).map(Path::of);
    }

    private static boolean free(int port) {
        try (var socket = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
            return socket.isBound();
        } catch (IOException e) {
            return false;
        }
    }
}

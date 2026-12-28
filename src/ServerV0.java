import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Serveur TCP local : lit une requête par ligne et renvoie une réponse par ligne. */
public final class ServerV0 implements AutoCloseable {
    public static final int DEFAULT_PORT = 6200;
    private static final Path JOURNAL_PATH = Path.of("data", "journal.log");
    private static final int WORKERS = 4;
    private static final int WAITING = 8;
    private static final int REQUEST_TIMEOUT_MS = 1500;
    private static final int CONNECTION_LIMIT_MS = 4000;
    private static final int REFUSAL_WAIT_MS = 100;

    private final Ledger ledger;
    private final ServerSocket listener;
    private final ExecutorService pool = new ThreadPoolExecutor(
            WORKERS, WORKERS, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(WAITING));
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor();

    public ServerV0(ServerSocket listener, Ledger ledger) {
        this.listener = listener;
        this.ledger = ledger;
    }

    public static void main(String[] args) {
        try {
            List<TestSwitch> switches = new ArrayList<>();
            List<String> accounts = new ArrayList<>();
            for (String arg : args) {
                if (arg.startsWith("--")) {
                    switches.add(TestSwitch.parse(arg));
                } else {
                    accounts.add(arg);
                }
            }
            run(accounts.isEmpty() ? Map.of("A", 100L, "B", 50L) : Protocol.parseBalances(accounts), switches);
        } catch (IOException | IllegalArgumentException e) {
            log("DEMARRAGE OU ARRET EN ERREUR : " + e.getMessage());
            System.exit(1);
        }
    }

    /** Le port est pris avant d'ouvrir le journal : deux serveurs ne peuvent pas écrire en même temps. */
    private static void run(Map<String, Long> initial, List<TestSwitch> switches) throws IOException {
        try (ServerSocket listener = listen(DEFAULT_PORT);
             Journal journal = new Journal(JOURNAL_PATH)) {
            boolean restarted = !journal.savedLines().isEmpty();
            Ledger ledger = Ledger.open(journal, initial, TestSwitch.around(journal::append, switches));
            try (ServerV0 server = new ServerV0(listener, ledger)) {
                log(restarted ? "REPRISE depuis " + JOURNAL_PATH : "NOUVEAU JOURNAL " + JOURNAL_PATH);
                log("SERVEUR PRET sur 127.0.0.1:" + server.port() + " " + ledger.summary());
                server.serve();
            }
        }
    }

    public static ServerSocket listen(int port) throws IOException {
        return new ServerSocket(port, 50, InetAddress.getLoopbackAddress());
    }

    public int port() {
        return listener.getLocalPort();
    }

    /** Accepte les clients jusqu'à l'appel de close(). */
    public void serve() {
        while (!listener.isClosed()) {
            Socket socket;
            try {
                socket = listener.accept();
            } catch (IOException e) {
                if (!listener.isClosed()) {
                    log("ACCEPT EN ECHEC " + e.getMessage());
                }
                continue;
            }
            try {
                pool.execute(() -> handle(socket));
            } catch (RejectedExecutionException e) {
                reject(socket);
            }
        }
    }

    @Override
    public void close() throws IOException {
        listener.close();
        pool.shutdown();
        try {
            pool.awaitTermination(REQUEST_TIMEOUT_MS * 2L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        watchdog.shutdownNow();
    }

    /** Le chien de garde ferme la connexion après 4 s, même si l'écriture vers le client est bloquée. */
    private void handle(Socket socket) {
        ScheduledFuture<?> limit = watchdog.schedule(() -> closeQuietly(socket),
                CONNECTION_LIMIT_MS, TimeUnit.MILLISECONDS);
        try (socket) {
            LineReader reader = new LineReader(socket, REQUEST_TIMEOUT_MS);
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    log("SERVEUR RECOIT : " + printable(line));
                    String response = execute(line);
                    log("SERVEUR REPOND : " + printable(line) + " -> " + response);
                    respond(socket, response);
                }
            } catch (Protocol.ProtocolException e) {
                refuse(socket, e.getMessage());
            } catch (SocketTimeoutException e) {
                refuse(socket, "TIMEOUT");
            }
        } catch (UncheckedIOException e) {
            log("JOURNAL EN PANNE, arret du serveur : " + e.getMessage());
            closeQuietly(listener);
        } catch (IOException e) {
            log("CONNEXION PERDUE " + e.getMessage());
        } finally {
            limit.cancel(false);
        }
    }

    private static void closeQuietly(Closeable resource) {
        try {
            resource.close();
        } catch (IOException e) {
            log("FERMETURE EN ECHEC " + e.getMessage());
        }
    }

    /** Une ligne invalide lance une exception : handle() répond l'erreur puis ferme la connexion. */
    private String execute(String line) throws Protocol.ProtocolException {
        Protocol.Request request = Protocol.parse(line);
        if (request instanceof Protocol.Transfer transfer) {
            return ledger.transfer(transfer);
        }
        return ledger.balance(((Protocol.Balance) request).account());
    }

    private static void reject(Socket socket) {
        try (socket) {
            refuse(socket, "BUSY");
        } catch (IOException e) {
            log("CONNEXION PERDUE " + e.getMessage());
        }
    }

    /** Répond l'erreur, puis lit ce qui est déjà arrivé pour que Windows n'annule pas la réponse. */
    private static void refuse(Socket socket, String code) throws IOException {
        log("CONNEXION FERMEE " + code);
        respond(socket, Protocol.error(code));
        socket.shutdownOutput();
        socket.setSoTimeout(REFUSAL_WAIT_MS);
        try {
            socket.getInputStream().read(new byte[Protocol.MAX_LINE_BYTES]);
        } catch (SocketTimeoutException e) {
            // Rien d'autre n'est arrivé : la réponse est déjà partie.
        }
    }

    private static void respond(Socket socket, String response) throws IOException {
        socket.getOutputStream().write((response + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /** Seul l'ASCII visible est affiché : un client ne peut pas fabriquer une fausse ligne de log. */
    private static String printable(String line) {
        return line.replaceAll("[^\\x20-\\x7E]", "?");
    }

    static void log(String message) {
        System.out.println(LocalTime.now().withNano(0) + " | " + message);
    }
}

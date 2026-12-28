import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/** Client de test : envoi simple, relance automatique ou envois simultanés. */
public final class Client {
    public static final Path HISTORY_PATH = Path.of("data", "history.log");
    private static final String VISIBLE = "[\\x20-\\x7E]*";
    private static final int RESPONSE_TIMEOUT_MS = 5000;
    private static final int MAX_ATTEMPTS = 10;
    private static final int RETRY_DELAY_MS = 1000;

    private final int port;
    private final History history;

    public Client(int port, History history) {
        this.port = port;
        this.history = history;
    }

    public static void main(String[] args) throws Exception {
        List<String> words = new ArrayList<>(Arrays.asList(args));
        boolean retry = words.remove("--retry");
        List<String> requests = splitRequests(words);
        if (requests.contains("") || (retry && requests.size() > 1)) {
            System.out.println("Usage : client.cmd BAL A");
            System.out.println("        client.cmd TX r1 A B 30");
            System.out.println("        client.cmd --retry TX r1 A B 30          (relance jusqu'a une reponse)");
            System.out.println("        client.cmd TX r1 A B 30 + TX r2 A B 20   (envois simultanes)");
            System.exit(1);
        }
        Client client = new Client(ServerV0.DEFAULT_PORT, new History(HISTORY_PATH));
        boolean answered = retry ? client.retry(requests.get(0)) : client.together(requests);
        System.exit(answered ? 0 : 2);
    }

    /** Envoie une demande, note l'envoi et son issue dans l'historique, puis retourne l'issue. */
    public String request(String request) throws IOException {
        if (!request.matches(VISIBLE)) {
            throw new IllegalArgumentException("caractere interdit dans la demande");
        }
        int number = history.sending(request);
        System.out.println("[" + number + "] CLIENT ENVOIE : " + request);
        String outcome;
        try {
            String response = send(port, request);
            boolean valid = response != null && response.matches("(OK|ERR)\\|" + VISIBLE);
            outcome = valid ? response : History.NO_REPLY;
        } catch (ConnectException e) {
            outcome = History.NOT_SENT;
        } catch (IOException | Protocol.ProtocolException e) {
            outcome = History.NO_REPLY;
        }
        history.finished(number, outcome);
        System.out.println("[" + number + "] " + describe(outcome));
        return outcome;
    }

    /** Retourne la réponse, ou null si le serveur ferme la connexion sans répondre. */
    public static String send(int port, String request) throws IOException, Protocol.ProtocolException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.getOutputStream().write((request + "\n").getBytes(StandardCharsets.UTF_8));
            return new LineReader(socket, RESPONSE_TIMEOUT_MS).readLine();
        }
    }

    /** Renvoie exactement la même demande, donc le même identifiant, jusqu'à obtenir une réponse. */
    private boolean retry(String request) throws IOException, InterruptedException {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            String outcome = request(request);
            if (isAnswer(outcome) && !outcome.equals(Protocol.error("BUSY"))) {
                return true;
            }
            Thread.sleep(RETRY_DELAY_MS);
        }
        return false;
    }

    private boolean together(List<String> requests) throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        AtomicBoolean allAnswered = new AtomicBoolean(true);
        List<Thread> threads = new ArrayList<>();
        for (String request : requests) {
            Thread thread = new Thread(() -> {
                try {
                    start.await();
                    if (!isAnswer(request(request))) {
                        allAnswered.set(false);
                    }
                } catch (IOException | InterruptedException e) {
                    System.out.println("ERREUR CLIENT : " + e.getMessage());
                    allAnswered.set(false);
                }
            });
            thread.start();
            threads.add(thread);
        }
        start.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
        return allAnswered.get();
    }

    private static boolean isAnswer(String outcome) {
        return !outcome.equals(History.NO_REPLY) && !outcome.equals(History.NOT_SENT);
    }

    private static String describe(String outcome) {
        switch (outcome) {
            case History.NO_REPLY:
                return "PAS DE REPONSE : resultat inconnu";
            case History.NOT_SENT:
                return "SERVEUR INJOIGNABLE : rien n'a ete envoye";
            default:
                return "CLIENT RECOIT : " + outcome;
        }
    }

    /** "TX r1 A B 30 + BAL A" devient deux demandes. */
    private static List<String> splitRequests(List<String> words) {
        List<String> requests = new ArrayList<>();
        List<String> current = new ArrayList<>();
        for (String word : words) {
            if (word.equals("+")) {
                requests.add(String.join("|", current));
                current.clear();
            } else {
                current.add(word);
            }
        }
        requests.add(String.join("|", current));
        return requests;
    }
}

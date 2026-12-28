import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Tue le serveur à des instants variés pendant que 4 clients envoient, puis relance tout. */
public final class CrashStressTest {
    private static final Path DIRECTORY = Path.of("out", "stress");
    private static final Path JOURNAL = DIRECTORY.resolve("data/journal.log");
    private static final Path HISTORY = DIRECTORY.resolve("data/history.log");
    private static final int ROUNDS = 8;
    private static final int CLIENTS = 4;

    public static void main(String[] args) throws Exception {
        Files.deleteIfExists(JOURNAL);
        Files.deleteIfExists(HISTORY);
        Client client = new Client(ServerV0.DEFAULT_PORT, new History(HISTORY));
        Random random = new Random(2026);
        List<String> unanswered = new ArrayList<>();
        int sent = 0;

        for (int round = 0; round < ROUNDS; round++) {
            List<Thread> threads = new ArrayList<>();
            ServerProcess server = new ServerProcess(DIRECTORY, false, "A=1000", "B=1000");
            for (int c = 0; c < CLIENTS; c++) {
                String prefix = "r" + round + "-" + c + "-";
                boolean forward = c % 2 == 0;
                Thread thread = new Thread(() -> sendUntilCrash(client, prefix, forward, unanswered));
                threads.add(thread);
                thread.start();
            }
            Thread.sleep(100 + random.nextInt(200));
            server.close();
            for (Thread thread : threads) {
                thread.join();
            }
        }
        List<String> lost = List.copyOf(unanswered);
        long savedWithoutReply = lost.stream().filter(CrashStressTest::inJournal).count();
        try (ServerProcess server = new ServerProcess(DIRECTORY, false)) {
            for (String request : lost) {
                String outcome = client.request(request);
                sent += outcome.startsWith("OK|TX|") || outcome.equals("ERR|FUNDS") ? 1 : 0;
            }
        }
        Check.equal("demandes sans reponse toutes resolues", lost.size(), sent);
        Check.equal("erreurs du controleur apres " + ROUNDS + " arrets", 0, Checker.check(JOURNAL, HISTORY));
        System.out.println("INFO : " + Files.readAllLines(JOURNAL).size() + " lignes de journal, " + lost.size()
                + " demandes sans reponse, dont " + savedWithoutReply + " deja enregistrees");
        Check.finish();
    }

    private static void sendUntilCrash(Client client, String prefix, boolean forward, List<String> unanswered) {
        try {
            for (int i = 0; ; i++) {
                String request = "TX|" + prefix + i + (forward ? "|A|B|" : "|B|A|") + (1 + i % 7);
                String outcome = client.request(request);
                if (outcome.equals(History.NO_REPLY) || outcome.equals(History.NOT_SENT)) {
                    synchronized (unanswered) {
                        unanswered.add(request);
                    }
                    return;
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean inJournal(String request) {
        try {
            return Files.readString(JOURNAL).contains(request + " => ");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

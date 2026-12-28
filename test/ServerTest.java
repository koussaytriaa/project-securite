import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Vérifie le serveur à travers de vraies connexions TCP locales. */
public final class ServerTest {
    private static final Map<String, Long> P3_ACCOUNTS = Map.of("A", 100L, "B", 50L);
    private static final Map<String, Long> TP3_ACCOUNTS = Map.of("alice", 1000L, "bob", 0L, "mallory", 0L);

    private interface Scenario {
        void run(int port) throws Exception;
    }

    public static void main(String[] args) throws Exception {
        withServer(TP3_ACCOUNTS, ServerTest::tp3Contract);
        withServer(ServerTest::normalRequests);
        withServer(ServerTest::framing);
        withServer(ServerTest::badInput);
        withServer(ServerTest::slowClient);
        withServer(ServerTest::saturation);
        withServer(ServerTest::concurrentClients);
        Check.finish();
    }

    /** Les exemples exacts du contrat V0 du TP3. */
    private static void tp3Contract(int port) throws Exception {
        Check.equal("TP3 solde", "OK|BAL|alice|1000", Client.send(port, "BAL|alice"));
        Check.equal("TP3 virement", "OK|TX|r104|alice=900|bob=100", Client.send(port, "TX|r104|alice|bob|100"));
    }

    private static void normalRequests(int port) throws Exception {
        Check.equal("solde", "OK|BAL|A|100", Client.send(port, "BAL|A"));
        Check.equal("virement", "OK|TX|r1|A=70|B=80", Client.send(port, "TX|r1|A|B|30"));
        Check.equal("relance", "OK|TX|r1|A=70|B=80", Client.send(port, "TX|r1|A|B|30"));
        Check.equal("montant change", "ERR|ID_COLLISION", Client.send(port, "TX|r1|A|B|35"));
    }

    private static void framing(int port) throws Exception {
        try (Socket socket = connect(port)) {
            LineReader reader = new LineReader(socket, 5000);
            write(socket, "TX|r1|A");
            Thread.sleep(200);
            write(socket, "|B|30\n");
            Check.equal("commande en deux morceaux", "OK|TX|r1|A=70|B=80", reader.readLine());
            write(socket, "BAL|A\nBAL|B\n");
            Check.equal("deux commandes ensemble (1)", "OK|BAL|A|70", reader.readLine());
            Check.equal("deux commandes ensemble (2)", "OK|BAL|B|80", reader.readLine());
        }
        try (Socket socket = connect(port)) {
            write(socket, "TX|r2|A|B|30");
            socket.shutdownOutput();
            Check.equal("fin sans LF", null, new LineReader(socket, 5000).readLine());
        }
        Check.equal("fin sans LF : aucun effet", "OK|BAL|A|70", Client.send(port, "BAL|A"));
    }

    private static void badInput(int port) throws Exception {
        Check.equal("montant negatif", "ERR|BAD_AMOUNT", Client.send(port, "TX|r1|A|B|-10"));
        Check.equal("compte inconnu", "ERR|UNKNOWN_ACCOUNT", Client.send(port, "TX|r1|A|Z|10"));
        Check.equal("CRLF", "ERR|BAD_AMOUNT", Client.send(port, "TX|r1|A|B|10\r"));
        Check.equal("512 octets", "ERR|BAD_COMMAND", Client.send(port, "X".repeat(512)));
        Check.equal("513 octets", "ERR|TOO_LONG", Client.send(port, "X".repeat(513)));
        try (Socket socket = connect(port)) {
            socket.getOutputStream().write(new byte[] {'B', 'A', 'L', '|', (byte) 0xFF, '\n'});
            Check.equal("UTF-8 invalide", "ERR|BAD_ENCODING", new LineReader(socket, 5000).readLine());
        }
        Check.equal("soldes inchanges", "OK|BAL|A|100", Client.send(port, "BAL|A"));
    }

    /** Un octet toutes les 300 ms : la limite de 1,5 s porte sur la ligne entière. */
    private static void slowClient(int port) throws Exception {
        try (Socket socket = connect(port)) {
            long start = System.nanoTime();
            Thread writer = new Thread(() -> {
                try {
                    while (true) {
                        write(socket, "T");
                        Thread.sleep(300);
                    }
                } catch (Exception e) {
                    // Le serveur a fermé la connexion : fin attendue.
                }
            });
            writer.start();
            Check.equal("client lent", "ERR|TIMEOUT", new LineReader(socket, 5000).readLine());
            long millis = (System.nanoTime() - start) / 1_000_000;
            Check.equal("coupe entre 1,3 et 2,5 s", "true", String.valueOf(millis >= 1300 && millis <= 2500));
        }
    }

    private static void saturation(int port) throws Exception {
        List<Socket> silent = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            silent.add(connect(port));
        }
        Check.equal("13e client", "ERR|BUSY", Client.send(port, "BAL|A"));
        for (Socket socket : silent) {
            socket.close();
        }
        Thread.sleep(300);
        Check.equal("service de nouveau disponible", "OK|BAL|A|100", Client.send(port, "BAL|A"));
    }

    /** 12 virements de 10 avec 100 en caisse : 10 acceptés, 2 refusés. */
    private static void concurrentClients(int port) throws Exception {
        ExecutorService clients = Executors.newFixedThreadPool(12);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                String request = "TX|c" + i + "|A|B|10";
                futures.add(clients.submit(() -> Client.send(port, request)));
            }
            int accepted = 0;
            int funds = 0;
            for (Future<String> future : futures) {
                String response = future.get();
                accepted += response.startsWith("OK|") ? 1 : 0;
                funds += response.equals("ERR|FUNDS") ? 1 : 0;
            }
            Check.equal("12 clients simultanes", "10 acceptes, 2 refuses", accepted + " acceptes, " + funds + " refuses");
        } finally {
            clients.shutdownNow();
        }
        Check.equal("solde A", "OK|BAL|A|0", Client.send(port, "BAL|A"));
        Check.equal("solde B", "OK|BAL|B|150", Client.send(port, "BAL|B"));
    }

    private static void withServer(Scenario scenario) throws Exception {
        withServer(P3_ACCOUNTS, scenario);
    }

    private static void withServer(Map<String, Long> accounts, Scenario scenario) throws Exception {
        try (ServerV0 server = new ServerV0(ServerV0.listen(0), new Ledger(accounts, line -> {}))) {
            new Thread(server::serve).start();
            scenario.run(server.port());
        }
    }

    private static Socket connect(int port) throws Exception {
        return new Socket(InetAddress.getLoopbackAddress(), port);
    }

    private static void write(Socket socket, String text) throws Exception {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.UTF_8));
    }
}

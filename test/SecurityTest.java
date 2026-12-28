import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Attaque notre propre serveur local et vérifie que chaque attaque échoue. */
public final class SecurityTest {
    private static final Map<String, Long> START = Map.of("A", 100L, "B", 50L);

    private interface Attack {
        void send(Socket socket) throws Exception;
    }

    public static void main(String[] args) throws Exception {
        webPage();
        occupyWorkers("4 clients qui gardent la connexion", socket -> {
            while (true) {
                write(socket, "BAL|A\n");
                Thread.sleep(500);
            }
        });
        occupyWorkers("4 clients qui ne lisent pas les reponses", socket -> {
            String many = "BAL|A\n".repeat(1000);
            while (true) {
                write(socket, many);
            }
        });
        fakeServer();
        newlineInRequest();
        idFlood();
        randomLines();
        Check.finish();
    }

    /** Une page Web peut envoyer un POST vers 127.0.0.1:6200 depuis le navigateur de la victime. */
    private static void webPage() throws Exception {
        try (ServerV0 server = start(); Socket socket = connect(server.port())) {
            write(socket, "POST / HTTP/1.1\r\nHost: 127.0.0.1:6200\r\n\r\nTX|evil|A|B|100\n");
            Thread.sleep(300);
            Check.equal("virement cache dans une requete HTTP", "OK|BAL|A|100", Client.send(server.port(), "BAL|A"));
        }
    }

    /** Bloque les 4 travailleurs, puis vérifie qu'un client normal finit par être servi. */
    private static void occupyWorkers(String name, Attack attack) throws Exception {
        List<Socket> sockets = new ArrayList<>();
        try (ServerV0 server = start()) {
            for (int i = 0; i < 4; i++) {
                Socket socket = connect(server.port());
                sockets.add(socket);
                Thread attacker = new Thread(() -> {
                    try {
                        attack.send(socket);
                    } catch (Exception e) {
                        // Connexion coupée : l'attaque est terminée.
                    }
                });
                attacker.setDaemon(true);
                attacker.start();
            }
            Thread.sleep(300);
            String response;
            try (Socket normal = connect(server.port())) {
                write(normal, "BAL|A\n");
                response = new LineReader(normal, 8000).readLine();
            } catch (IOException e) {
                response = "aucune reponse en 8 s";
            }
            Check.equal(name, "OK|BAL|A|100", response);
            for (Socket socket : sockets) {
                socket.close();
            }
        }
    }

    /** Un faux serveur glisse de fausses lignes dans l'historique avec un CR. */
    private static void fakeServer() throws Exception {
        Path path = Files.createTempFile("p3-history", ".log");
        try (ServerSocket fake = ServerV0.listen(0)) {
            Thread thread = new Thread(() -> {
                try (Socket socket = fake.accept()) {
                    new LineReader(socket, 2000).readLine();
                    write(socket, "ERR|X\rENVOI|2|TX|faux|A|B|1\n");
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
            thread.start();
            new Client(fake.getLocalPort(), new History(path)).request("TX|r1|A|B|30");
            thread.join();
            Check.equal("faux serveur : lignes dans l'historique", 2L, Files.readString(path).lines().count());
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static void newlineInRequest() throws Exception {
        Path path = Files.createTempFile("p3-history", ".log");
        try (ServerV0 server = start()) {
            String outcome;
            try {
                outcome = new Client(server.port(), new History(path)).request("BAL|A\nTX|evil|A|B|100");
            } catch (IllegalArgumentException e) {
                outcome = "refus";
            }
            Check.equal("saut de ligne dans une demande", "refus", outcome);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    /** Des identifiants sans fin rempliraient la mémoire et le disque. */
    private static void idFlood() {
        Ledger ledger = new Ledger(START, line -> {});
        ledger.transfer(new Protocol.Transfer("r1", "A", "B", 30));
        String last = "";
        for (int i = 0; i < 100_001; i++) {
            last = ledger.transfer(new Protocol.Transfer("flood" + i, "A", "B", 1_000_000));
        }
        Check.equal("100 001 identifiants inutiles", "ERR|FULL", last);
        Check.equal("un ID deja connu repond toujours", "OK|TX|r1|A=70|B=80",
                ledger.transfer(new Protocol.Transfer("r1", "A", "B", 30)));
    }

    /** Lignes abîmées au hasard : soit refus propre, soit une seule écriture possible de la demande. */
    private static void randomLines() {
        Random random = new Random(2026);
        String alphabet = "TXBALr1|=> -+0123456789\r\n\t\u0000\u00e9\u0663\u2028";
        int wrong = 0;
        for (int i = 0; i < 300_000; i++) {
            StringBuilder line = new StringBuilder("TX|r1|A|B|30");
            for (int change = random.nextInt(4); change >= 0; change--) {
                char c = alphabet.charAt(random.nextInt(alphabet.length()));
                int position = random.nextInt(line.length());
                if (random.nextBoolean()) {
                    line.setCharAt(position, c);
                } else {
                    line.insert(position, c);
                }
            }
            try {
                boolean canonical = !(Protocol.parse(line.toString()) instanceof Protocol.Transfer transfer)
                        || Protocol.format(transfer).equals(line.toString());
                wrong += canonical ? 0 : 1;
            } catch (Protocol.ProtocolException e) {
                // Refus propre.
            } catch (RuntimeException e) {
                wrong++;
            }
        }
        Check.equal("300 000 lignes aleatoires, anomalies", 0, wrong);
    }

    private static ServerV0 start() throws IOException {
        ServerV0 server = new ServerV0(ServerV0.listen(0), new Ledger(START, line -> {}));
        new Thread(server::serve).start();
        return server;
    }

    private static Socket connect(int port) throws IOException {
        return new Socket(InetAddress.getLoopbackAddress(), port);
    }

    private static void write(Socket socket, String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.UTF_8));
    }
}

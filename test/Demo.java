import java.nio.file.Files;
import java.nio.file.Path;

/** Rejoue les quatre tests du sujet avec un vrai serveur, puis contrôle les fichiers produits. */
public final class Demo {
    private static final Path DIRECTORY = Path.of("out", "demo");
    private static final Path JOURNAL = DIRECTORY.resolve("data/journal.log");
    private static final Path HISTORY = DIRECTORY.resolve("data/history.log");
    private static final String R1 = "TX|r1|A|B|30";
    private static final String R1_RESULT = "OK|TX|r1|A=70|B=80";

    public static void main(String[] args) throws Exception {
        Files.deleteIfExists(JOURNAL);
        Files.deleteIfExists(HISTORY);
        Client client = new Client(ServerV0.DEFAULT_PORT, new History(HISTORY));

        title("Test 1 : arret apres enregistrement et avant reponse");
        try (ServerProcess server = new ServerProcess(DIRECTORY, true, "--crash=after-save:r1")) {
            Check.equal("le client ne recoit rien", "SANS_REPONSE", client.request(R1));
            Check.equal("le serveur s'est arrete brutalement", TestSwitch.CRASH_EXIT_CODE, server.exitCode());
        }

        title("Test 4 : pas de reponse ne prouve pas un echec (avant la relance)");
        Check.equal("r1 est dans le journal", true, Files.readString(JOURNAL).contains(R1 + " => " + R1_RESULT));
        Check.equal("erreurs du controleur avant relance", 0, Checker.check(JOURNAL, HISTORY));

        title("Test 1, suite : redemarrage et relance du meme ID");
        try (ServerProcess server = new ServerProcess(DIRECTORY, true)) {
            Check.equal("A apres reprise", "OK|BAL|A|70", client.request("BAL|A"));
            Check.equal("relance de r1", R1_RESULT, client.request(R1));
            Check.equal("A sans second debit", "OK|BAL|A|70", client.request("BAL|A"));
            Check.equal("B sans second credit", "OK|BAL|B|80", client.request("BAL|B"));

            title("Test 2 : meme ID avec un montant de 35");
            Check.equal("r1 avec 35", "ERR|ID_COLLISION", client.request("TX|r1|A|B|35"));
        }

        title("Test 3 : relance de r1 pendant le traitement de r2");
        try (ServerProcess server = new ServerProcess(DIRECTORY, true, "--pause=before-save:r2")) {
            String[] r2Result = new String[1];
            Thread other = new Thread(() -> {
                try {
                    r2Result[0] = client.request("TX|r2|A|B|20");
                } catch (Exception e) {
                    r2Result[0] = e.toString();
                }
            });
            other.start();
            server.waitFor("PAUSE");
            Check.equal("relance de r1", R1_RESULT, client.request(R1));
            other.join();
            Check.equal("r2", "OK|TX|r2|A=50|B=100", r2Result[0]);
            server.waitFor("SERVEUR REPOND : TX|r2");
            Check.equal("r1 est arrive avant la fin de r2", true,
                    server.position("SERVEUR RECOIT : " + R1) < server.position("SERVEUR REPOND : TX|r2"));
        }

        title("Complement : arret avant enregistrement, le virement n'a pas eu lieu");
        try (ServerProcess server = new ServerProcess(DIRECTORY, true, "--crash=before-save:r3")) {
            Check.equal("le client ne recoit rien", "SANS_REPONSE", client.request("TX|r3|A|B|5"));
            Check.equal("arret brutal", TestSwitch.CRASH_EXIT_CODE, server.exitCode());
        }
        Check.equal("r3 absent du journal", false, Files.readString(JOURNAL).contains("|r3|"));
        try (ServerProcess server = new ServerProcess(DIRECTORY, true)) {
            Check.equal("relance de r3", "OK|TX|r3|A=45|B=105", client.request("TX|r3|A|B|5"));
        }

        title("Controle final");
        Check.equal("erreurs du controleur", 0, Checker.check(JOURNAL, HISTORY));
        Check.equal("journal identique a chaque execution", """
                INIT|A=100|B=50
                TX|r1|A|B|30 => OK|TX|r1|A=70|B=80
                TX|r2|A|B|20 => OK|TX|r2|A=50|B=100
                TX|r3|A|B|5 => OK|TX|r3|A=45|B=105
                """, Files.readString(JOURNAL));
        Check.finish();
    }

    private static void title(String text) {
        System.out.println();
        System.out.println("### " + text);
    }
}

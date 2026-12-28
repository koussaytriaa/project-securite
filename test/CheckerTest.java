import java.nio.file.Files;
import java.nio.file.Path;

/** Donne au contrôleur des fichiers corrects puis falsifiés : il doit repérer chaque fraude. */
public final class CheckerTest {
    private static final String INIT = "INIT|A=100|B=50\n";
    private static final String R1 = "TX|r1|A|B|30 => OK|TX|r1|A=70|B=80\n";
    private static final String SENT = "ENVOI|1|TX|r1|A|B|30\n";
    private static final String REPLY = "REPONSE|1|OK|TX|r1|A=70|B=80\n";
    private static final String LOST = "SANS_REPONSE|1\n";

    public static void main(String[] args) throws Exception {
        verdict("cas normal", true, INIT + R1, SENT + REPLY);
        verdict("sans reponse mais enregistre", true, INIT + R1, SENT + LOST);
        verdict("sans reponse et sans effet", true, INIT, SENT + LOST);
        verdict("client arrete avant de noter l'issue", true, INIT + R1, SENT);
        verdict("relance", true, INIT + R1, SENT + LOST + "ENVOI|2|TX|r1|A|B|30\nREPONSE|2|OK|TX|r1|A=70|B=80\n");
        verdict("collision justifiee", true, INIT + R1,
                SENT + REPLY + "ENVOI|2|TX|r1|A|B|35\nREPONSE|2|ERR|ID_COLLISION\n");

        verdict("double debit", false, INIT + R1 + "TX|r1|A|B|30 => OK|TX|r1|A=40|B=110\n", SENT + REPLY);
        verdict("solde faux", false, INIT + R1.replace("A=70", "A=60"), SENT + LOST);
        verdict("argent cree", false, INIT + R1.replace("B=80", "B=90"), SENT + LOST);
        verdict("effet jamais demande", false, INIT + R1, "ENVOI|1|TX|r2|A|B|30\n" + LOST);
        verdict("montant different de la demande", false, INIT + R1, SENT.replace("30", "35") + LOST);
        verdict("succes annonce puis efface du journal", false, INIT, SENT + REPLY);
        verdict("reponse differente du journal", false, INIT + R1, SENT + REPLY.replace("A=70", "A=40"));
        verdict("collision acceptee", false, INIT + R1,
                SENT + REPLY + "ENVOI|2|TX|r1|A|B|35\nREPONSE|2|OK|TX|r1|A=70|B=80\n");
        verdict("refus injustifie", false, INIT + "TX|r1|A|B|30 => ERR|FUNDS\n", SENT + LOST);
        verdict("montant negatif", false, INIT + "TX|r1|A|B|-30 => OK|TX|r1|A=130|B=20\n",
                SENT.replace("30", "-30") + LOST);
        verdict("solde lu impossible", false, INIT + R1, SENT + REPLY + "ENVOI|2|BAL|A\nREPONSE|2|OK|BAL|A|999\n");
        Check.finish();
    }

    private static void verdict(String name, boolean valid, String journal, String history) throws Exception {
        Path directory = Files.createTempDirectory("p3-checker");
        Path journalPath = directory.resolve("journal.log");
        Path historyPath = directory.resolve("history.log");
        try {
            Files.writeString(journalPath, journal);
            Files.writeString(historyPath, history);
            Check.equal(name, valid ? "conforme" : "fraude",
                    Checker.check(journalPath, historyPath) == 0 ? "conforme" : "fraude");
        } finally {
            Files.deleteIfExists(journalPath);
            Files.deleteIfExists(historyPath);
            Files.delete(directory);
        }
    }
}

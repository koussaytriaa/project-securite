import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;

/** Vérifie l'enregistrement et la reprise après arrêt. */
public final class JournalTest {
    private static final Map<String, Long> START = Map.of("A", 100L, "B", 50L);
    private static final Protocol.Transfer R1 = new Protocol.Transfer("r1", "A", "B", 30);
    private static final Protocol.Transfer R2 = new Protocol.Transfer("r2", "A", "B", 500);

    public static void main(String[] args) throws Exception {
        Path path = Files.createTempFile("p3-journal", ".log");
        try {
            restart(path);
            incompleteLastLine(path);
            corruptedLines(path);
            diskFailure(path);
            serverRestart(path);
        } finally {
            Files.deleteIfExists(path);
        }
        Check.finish();
    }

    private static void restart(Path path) throws Exception {
        try (Journal journal = new Journal(path)) {
            Ledger ledger = Ledger.open(journal, START);
            ledger.transfer(R1);
            ledger.transfer(R1);
            ledger.transfer(R2);
        }
        Check.equal("contenu du journal",
                "INIT|A=100|B=50\n"
                        + "TX|r1|A|B|30 => OK|TX|r1|A=70|B=80\n"
                        + "TX|r2|A|B|500 => ERR|FUNDS\n",
                Files.readString(path));
        String before = Files.readString(path);
        try (Journal journal = new Journal(path)) {
            Ledger ledger = Ledger.open(journal, Map.of("A", 999L));
            Check.equal("soldes et ID apres reprise", "A=70|B=80 (2 ID connus)", ledger.summary());
            Check.equal("relance de r1", "OK|TX|r1|A=70|B=80", ledger.transfer(R1));
            Check.equal("relance de r2", "ERR|FUNDS", ledger.transfer(R2));
            Check.equal("r1 avec 35", "ERR|ID_COLLISION",
                    ledger.transfer(new Protocol.Transfer("r1", "A", "B", 35)));
        }
        Check.equal("les relances n'ecrivent rien", before, Files.readString(path));
    }

    /** Arrêt pendant l'écriture : la ligne sans LF n'a jamais été confirmée. */
    private static void incompleteLastLine(Path path) throws Exception {
        String complete = "INIT|A=100|B=50\nTX|r1|A|B|30 => OK|TX|r1|A=70|B=80\n";
        Files.writeString(path, complete + "TX|r5|A|B|10 => OK|TX|r5|A=6");
        try (Journal journal = new Journal(path)) {
            Ledger ledger = Ledger.open(journal, START);
            Check.equal("ligne incomplete ignoree", "A=70|B=80 (1 ID connus)", ledger.summary());
            ledger.transfer(new Protocol.Transfer("r5", "A", "B", 10));
        }
        Check.equal("journal propre ensuite",
                complete + "TX|r5|A|B|10 => OK|TX|r5|A=60|B=90\n", Files.readString(path));

        Files.writeString(path, "INIT|A=1");
        try (Journal journal = new Journal(path)) {
            Check.equal("INIT incomplet : nouveau depart", "A=100|B=50 (0 ID connus)",
                    Ledger.open(journal, START).summary());
        }
    }

    private static void corruptedLines(Path path) throws Exception {
        String r1 = "TX|r1|A|B|30 => OK|TX|r1|A=70|B=80\n";
        refusedJournal(path, "solde modifie a la main", "INIT|A=100|B=50\n" + r1.replace("A=70", "A=90"));
        refusedJournal(path, "ID en double", "INIT|A=100|B=50\n" + r1 + r1);
        refusedJournal(path, "INIT manquant", r1);
        refusedJournal(path, "ligne abimee au milieu", "INIT|A=100|B=50\nTX|r0|A|\n" + r1);
    }

    private static void refusedJournal(Path path, String name, String content) throws Exception {
        Files.writeString(path, content);
        try (Journal journal = new Journal(path)) {
            Check.equal(name, "refus", Ledger.open(journal, START).summary());
        } catch (IOException e) {
            Check.equal(name, "refus", "refus");
        }
        Check.equal(name + " : fichier intact", content, Files.readString(path));
    }

    /** Le fichier fermé simule un disque en panne. */
    private static void diskFailure(Path path) throws Exception {
        Files.writeString(path, "", StandardOpenOption.TRUNCATE_EXISTING);
        Journal journal = new Journal(path);
        Ledger ledger = Ledger.open(journal, START);
        journal.close();
        for (int attempt = 1; attempt <= 2; attempt++) {
            String outcome;
            try {
                outcome = ledger.transfer(R1);
            } catch (UncheckedIOException e) {
                outcome = "exception";
            }
            Check.equal("disque en panne, essai " + attempt, "exception", outcome);
        }
        Check.equal("memoire inchangee", "A=100|B=50 (0 ID connus)", ledger.summary());
    }

    private static void serverRestart(Path path) throws Exception {
        Files.writeString(path, "", StandardOpenOption.TRUNCATE_EXISTING);
        for (int start = 1; start <= 2; start++) {
            try (Journal journal = new Journal(path);
                 ServerV0 server = new ServerV0(ServerV0.listen(0), Ledger.open(journal, START))) {
                new Thread(server::serve).start();
                Check.equal("serveur, demarrage " + start, "OK|TX|r1|A=70|B=80",
                        Client.send(server.port(), "TX|r1|A|B|30"));
                Check.equal("solde A, demarrage " + start, "OK|BAL|A|70", Client.send(server.port(), "BAL|A"));
            }
        }
    }
}

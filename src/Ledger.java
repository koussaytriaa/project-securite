import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Tient les soldes et mémorise le résultat de chaque identifiant déjà traité. */
public final class Ledger {
    private static final int MAX_IDS = 100_000;
    private static final String ARROW = " => ";
    private static final String INIT = "INIT|";

    private record Entry(Protocol.Transfer request, String result) {}

    private final Map<String, Long> balances;
    private final Map<String, Entry> processed = new HashMap<>();
    private final Consumer<String> recorder;

    /** recorder enregistre une ligne durablement, ou lance une exception. */
    public Ledger(Map<String, Long> initialBalances, Consumer<String> recorder) {
        long total = 0;
        for (long balance : initialBalances.values()) {
            if (balance < 0) {
                throw new IllegalArgumentException("solde initial négatif");
            }
            total = Math.addExact(total, balance);
        }
        this.balances = new TreeMap<>(initialBalances);
        this.recorder = recorder;
    }

    /** Journal vide : démarre avec initialBalances. Sinon : reconstruit tout depuis le journal. */
    public static Ledger open(Journal journal, Map<String, Long> initialBalances) throws IOException {
        return open(journal, initialBalances, journal::append);
    }

    /** Même chose, avec un recorder qui entoure journal.append (interrupteurs de test). */
    public static Ledger open(Journal journal, Map<String, Long> initialBalances, Consumer<String> recorder)
            throws IOException {
        List<String> lines = journal.savedLines();
        if (lines.isEmpty()) {
            Ledger ledger = new Ledger(initialBalances, recorder);
            journal.append(INIT + Protocol.formatBalances(ledger.balances));
            return ledger;
        }
        int number = 1;
        try {
            Ledger ledger = new Ledger(readInit(lines.get(0)), recorder);
            for (String line : lines.subList(1, lines.size())) {
                number++;
                ledger.restore(line);
            }
            return ledger;
        } catch (Protocol.ProtocolException | RuntimeException e) {
            throw new IOException("journal invalide, ligne " + number + " : " + e.getMessage(), e);
        }
    }

    public synchronized String balance(String account) {
        Long balance = balances.get(account);
        if (balance == null) {
            return Protocol.error("UNKNOWN_ACCOUNT");
        }
        return "OK|BAL|" + account + "|" + balance;
    }

    public synchronized String transfer(Protocol.Transfer request) {
        Entry known = processed.get(request.id());
        if (known != null) {
            return known.request().equals(request) ? known.result() : Protocol.error("ID_COLLISION");
        }
        if (!accountsExist(request)) {
            return Protocol.error("UNKNOWN_ACCOUNT");
        }
        if (processed.size() >= MAX_IDS) {
            return Protocol.error("FULL");
        }
        String result = decide(request);
        recorder.accept(Protocol.format(request) + ARROW + result);
        apply(request, result);
        return result;
    }

    public synchronized String summary() {
        return Protocol.formatBalances(balances) + " (" + processed.size() + " ID connus)";
    }

    /** Calcule le résultat sans rien modifier. */
    private String decide(Protocol.Transfer request) {
        long source = balances.get(request.source());
        long destination = balances.get(request.destination());
        if (source < request.amount()) {
            return Protocol.error("FUNDS");
        }
        return "OK|TX|" + request.id()
                + "|" + request.source() + "=" + (source - request.amount())
                + "|" + request.destination() + "=" + (destination + request.amount());
    }

    /** Modifie la mémoire selon un résultat déjà enregistré. */
    private void apply(Protocol.Transfer request, String result) {
        if (result.startsWith("OK|")) {
            balances.merge(request.source(), -request.amount(), Long::sum);
            balances.merge(request.destination(), request.amount(), Long::sum);
        }
        processed.put(request.id(), new Entry(request, result));
    }

    /** Rejoue une ligne du journal et vérifie qu'elle redonne le résultat enregistré. */
    private void restore(String line) throws Protocol.ProtocolException {
        String[] parts = line.split(ARROW, -1);
        if (parts.length != 2 || !(Protocol.parse(parts[0]) instanceof Protocol.Transfer request)) {
            throw new IllegalArgumentException("format inattendu");
        }
        if (processed.containsKey(request.id())) {
            throw new IllegalArgumentException("ID " + request.id() + " en double");
        }
        if (!accountsExist(request) || !decide(request).equals(parts[1])) {
            throw new IllegalArgumentException("résultat incohérent pour " + request.id());
        }
        apply(request, parts[1]);
    }

    private boolean accountsExist(Protocol.Transfer request) {
        return balances.containsKey(request.source()) && balances.containsKey(request.destination());
    }

    private static Map<String, Long> readInit(String line) {
        if (!line.startsWith(INIT)) {
            throw new IllegalArgumentException("INIT attendu");
        }
        return Protocol.parseBalances(Arrays.asList(line.substring(INIT.length()).split("\\|", -1)));
    }
}

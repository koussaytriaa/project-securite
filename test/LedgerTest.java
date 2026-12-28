import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Vérifie les virements, l'idempotence et la concurrence du Ledger. */
public final class LedgerTest {
    private static final int THREADS = 12;
    private static final int ROUNDS = 500;

    public static void main(String[] args) throws Exception {
        sequential();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            sameIdConcurrently(pool);
            differentIdsConcurrently(pool);
        } finally {
            pool.shutdownNow();
        }
        Check.finish();
    }

    private static void sequential() {
        Ledger ledger = newLedger();
        Check.equal("virement valide", "OK|TX|r1|A=70|B=80", ledger.transfer(tx("r1", "A", "B", 30)));
        Check.equal("relance identique", "OK|TX|r1|A=70|B=80", ledger.transfer(tx("r1", "A", "B", 30)));
        Check.equal("A apres relance", "OK|BAL|A|70", ledger.balance("A"));
        Check.equal("meme ID, montant 35", "ERR|ID_COLLISION", ledger.transfer(tx("r1", "A", "B", 35)));
        Check.equal("meme ID, autre destination", "ERR|ID_COLLISION", ledger.transfer(tx("r1", "A", "C", 30)));
        Check.equal("meme ID, autre source", "ERR|ID_COLLISION", ledger.transfer(tx("r1", "C", "B", 30)));
        Check.equal("compte inconnu", "ERR|UNKNOWN_ACCOUNT", ledger.transfer(tx("r2", "A", "Z", 10)));
        Check.equal("fonds insuffisants", "ERR|FUNDS", ledger.transfer(tx("r3", "A", "B", 71)));
        ledger.transfer(tx("r4", "B", "A", 50));
        Check.equal("relance d'un refus", "ERR|FUNDS", ledger.transfer(tx("r3", "A", "B", 71)));
        Check.equal("A final", "OK|BAL|A|120", ledger.balance("A"));
        Check.equal("B final", "OK|BAL|B|30", ledger.balance("B"));
    }

    /** 12 threads envoient le meme virement : un seul debit. */
    private static void sameIdConcurrently(ExecutorService pool) throws Exception {
        int wrong = 0;
        for (int round = 0; round < ROUNDS; round++) {
            Ledger ledger = newLedger();
            List<String> results = together(pool, ledger, false);
            boolean ok = new HashSet<>(results).equals(Set.of("OK|TX|r|A=70|B=80"))
                    && ledger.balance("A").equals("OK|BAL|A|70")
                    && ledger.balance("B").equals("OK|BAL|B|80");
            wrong += ok ? 0 : 1;
        }
        Check.equal("12 threads, meme ID, tours faux sur " + ROUNDS, "0", String.valueOf(wrong));
    }

    /** 12 virements differents de 30 avec 100 en caisse : exactement 3 acceptes. */
    private static void differentIdsConcurrently(ExecutorService pool) throws Exception {
        int wrong = 0;
        for (int round = 0; round < ROUNDS; round++) {
            Ledger ledger = newLedger();
            long accepted = together(pool, ledger, true).stream().filter(r -> r.startsWith("OK|")).count();
            boolean ok = accepted == 3
                    && ledger.balance("A").equals("OK|BAL|A|10")
                    && ledger.balance("B").equals("OK|BAL|B|140");
            wrong += ok ? 0 : 1;
        }
        Check.equal("12 threads, ID differents, tours faux sur " + ROUNDS, "0", String.valueOf(wrong));
    }

    /** Fait partir les 12 virements au meme moment. */
    private static List<String> together(ExecutorService pool, Ledger ledger, boolean distinctIds) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            Protocol.Transfer request = tx(distinctIds ? "r" + i : "r", "A", "B", 30);
            futures.add(pool.submit(() -> {
                start.await();
                return ledger.transfer(request);
            }));
        }
        start.countDown();
        List<String> results = new ArrayList<>();
        for (Future<String> future : futures) {
            results.add(future.get());
        }
        return results;
    }

    private static Ledger newLedger() {
        return new Ledger(Map.of("A", 100L, "B", 50L, "C", 0L), line -> {});
    }

    private static Protocol.Transfer tx(String id, String source, String destination, long amount) {
        return new Protocol.Transfer(id, source, destination, amount);
    }
}

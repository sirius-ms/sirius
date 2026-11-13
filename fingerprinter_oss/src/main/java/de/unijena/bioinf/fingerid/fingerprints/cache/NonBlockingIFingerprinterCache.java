package de.unijena.bioinf.fingerid.fingerprints.cache;

import de.unijena.bioinf.ChemistryBase.fp.CdkFingerprintVersion;
import de.unijena.bioinf.fingerid.Fingerprinter;
import org.openscience.cdk.exception.CDKException;
import org.openscience.cdk.fingerprint.IFingerprinter;
import org.openscience.cdk.fingerprint.SubstructureFingerprinter;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Hands out fingerprinters for full (unmasked) fingerprints.
 * <p>
 * SMARTS-based fingerprinters ({@link SubstructureFingerprinter} and its subclasses) are created once per type, on first
 * use, and shared by all threads; see {@link MaskedIFingerprinterCache} for why that is safe. They are the large ones
 * (about 115 MB for all types together), so memory no longer grows with the number of threads.
 * <p>
 * All other types keep one instance per concurrent caller: a caller takes a pooled instance or creates one and never
 * waits, and up to {@code cacheSize} instances per type are kept for reuse. The only wait is for the first use of a
 * type, while another thread creates it.
 */
public class NonBlockingIFingerprinterCache implements IFingerprinterCache {

    private final Map<CdkFingerprintVersion.USED_FINGERPRINTS, Queue<IFingerprinter>> fingerprinterCache;
    /** per type: the instance all threads share, or empty for types that are pooled; set on first use */
    private final Map<CdkFingerprintVersion.USED_FINGERPRINTS, Optional<IFingerprinter>> sharedFingerprinters = new ConcurrentHashMap<>();

    public NonBlockingIFingerprinterCache(int cacheSize) {
        this.fingerprinterCache = initCacheMap(cacheSize);
    }

    public NonBlockingIFingerprinterCache() {
        this(-1);
    }

    private Map<CdkFingerprintVersion.USED_FINGERPRINTS, Queue<IFingerprinter>> initCacheMap(int cacheSize) {
        Map<CdkFingerprintVersion.USED_FINGERPRINTS, Queue<IFingerprinter>> tmp = new ConcurrentHashMap<>();
        for (CdkFingerprintVersion.USED_FINGERPRINTS usedFps : CdkFingerprintVersion.USED_FINGERPRINTS.values())
            tmp.put(usedFps, cacheSize < 1 ? new ConcurrentLinkedQueue<>() : new ArrayBlockingQueue<>(cacheSize));
        return Collections.unmodifiableMap(tmp);
    }

    private Optional<IFingerprinter> sharedFingerprinter(CdkFingerprintVersion.USED_FINGERPRINTS fp) {
        final Optional<IFingerprinter> known = sharedFingerprinters.get(fp);
        if (known != null)
            return known;
        return sharedFingerprinters.computeIfAbsent(fp, type -> {
            final IFingerprinter first = Fingerprinter.getFingerprinter(type);
            if (first instanceof SubstructureFingerprinter)
                return Optional.of(first);
            fingerprinterCache.get(type).offer(first);
            return Optional.empty();
        });
    }

    @Override
    public <R> R applyFingerprinter(CdkFingerprintVersion.USED_FINGERPRINTS fp, Function<IFingerprinter, R> function) throws CDKException {
        final Optional<IFingerprinter> shared = sharedFingerprinter(fp);
        if (shared.isPresent())
            return function.apply(shared.get());

        IFingerprinter fprinter = fingerprinterCache.get(fp).poll();
        if (fprinter == null)
            fprinter = Fingerprinter.getFingerprinter(fp);
        try {
            return function.apply(fprinter);
        } finally {
            fingerprinterCache.get(fp).offer(fprinter);
        }
    }
}

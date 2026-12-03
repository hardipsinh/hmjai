package com.hmjai.knowledge;

import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

@Component
@EnableScheduling
public class KnowledgeWorker {
    private final KnowledgeRepository repository;
    private final SafePageFetcher fetcher;
    private final EmbeddingClient embeddings;
    private final Semaphore slots = new Semaphore(2);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public KnowledgeWorker(KnowledgeRepository repository, SafePageFetcher fetcher, EmbeddingClient embeddings) {
        this.repository=repository;
        this.fetcher=fetcher;
        this.embeddings=embeddings;
    }

    public void validate(String url) { fetcher.validate(url); }

    @Scheduled(fixedDelayString="${HMJAI_KNOWLEDGE_POLL_MS:1000}")
    public void poll() {
        while (slots.tryAcquire()) {
            Optional<KnowledgeRepository.Lease> claimed;
            try { claimed=repository.claim(null); }
            catch (RuntimeException unavailable) { slots.release(); return; }
            if (claimed.isEmpty()) { slots.release(); return; }
            executor.submit(() -> {
                try { process(claimed.get(),Instant.now().plusSeconds(120)); }
                finally { slots.release(); }
            });
        }
    }

    /** Opportunistic inline ingestion lets a newly acquired source participate in the same answer. */
    public void process(UUID id, Instant deadline) {
        if (!slots.tryAcquire()) return;
        try { repository.claim(id).ifPresent(lease -> process(lease,deadline)); }
        finally { slots.release(); }
    }

    private void process(KnowledgeRepository.Lease lease,Instant deadline) {
        try {
            UUID source = lease.job().sourceId();
            if (source == null) source=repository.store(lease,fetcher.fetch(lease.job().url(),deadline));
            boolean complete=true;
            for (KnowledgeRepository.Passage passage: repository.unembedded(source)) {
                if (!Instant.now().isBefore(deadline)) { complete=false; break; }
                Optional<float[]> vector=embeddings.embed(passage.text(),deadline);
                if (vector.isEmpty()) { complete=false; break; }
                if (!repository.saveEmbedding(lease,passage,vector.get())) { complete=false; break; }
            }
            repository.complete(lease,source,complete);
        } catch (Exception failed) {
            repository.fail(lease,failed.getMessage());
        }
    }

    @PreDestroy public void close() { executor.shutdownNow(); }
}

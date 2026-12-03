package com.hmjai.knowledge;

import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class KnowledgeService {
    public record Source(UUID id,String url,String title,Instant retrievedAt) { }
    public record TextSource(UUID id,String title,String text,long version,Instant retrievedAt) { }
    public record Context(String text,List<Source> sources,String version,boolean internetUsed) { }
    private static final Pattern URL = Pattern.compile("https://[^\\s<>\"']+",Pattern.CASE_INSENSITIVE);
    private final KnowledgeRepository repository;
    private final EmbeddingClient embeddings;
    private final KnowledgeWorker worker;

    public KnowledgeService(KnowledgeRepository repository,EmbeddingClient embeddings,KnowledgeWorker worker) {
        this.repository=repository;
        this.embeddings=embeddings;
        this.worker=worker;
    }

    public Context prepare(String text,boolean onlineAllowed,Instant deadline) {
        List<KnowledgeRepository.Hit> hits=new ArrayList<>();
        List<String> notices=new ArrayList<>();
        boolean internetUsed=false;
        if (onlineAllowed) {
            var urls=URL.matcher(text).results().map(m->m.group().replaceAll("[.,;!?)\\]]+$", "")).distinct().limit(3).toList();
            for (String url:urls) {
                if (!Instant.now().isBefore(deadline)) { notices.add("Source acquisition deadline reached; additional URL ingestion is pending."); break; }
                try {
                    worker.validate(url);
                    Optional<UUID> fresh=repository.freshSource(url);
                    if (fresh.isPresent()) { hits.addAll(repository.sourceHits(fresh.get(),4)); continue; }
                    UUID job=repository.enqueue(url);
                    internetUsed=true;
                    Instant acquisitionDeadline=Instant.now().plusSeconds(15);
                    if (acquisitionDeadline.isAfter(deadline)) acquisitionDeadline=deadline;
                    worker.process(job,acquisitionDeadline);
                    KnowledgeRepository.Job state=await(job,acquisitionDeadline);
                    if (state.sourceId()!=null) hits.addAll(repository.sourceHits(state.sourceId(),4));
                    else notices.add("URL acquisition " + state.status().toLowerCase(Locale.ROOT) + " (job " + job + "): "
                            + Optional.ofNullable(state.error()).orElse("ingestion pending; no source evidence available yet"));
                } catch (IllegalArgumentException rejected) {
                    notices.add("URL rejected by administrator network policy: " + url.substring(0,Math.min(200,url.length())));
                }
            }
            if (urls.isEmpty()) notices.add("Online mode requires an explicit HTTPS source URL on the administrator allowlist; no internet acquisition performed.");
        }
        Optional<float[]> query=embeddings.embed(text,deadline);
        if (query.isEmpty()) notices.add("Local embedding runtime unavailable or deadline reached; using lexical knowledge retrieval. Saved sources awaiting embeddings will retry automatically.");
        if (Instant.now().isBefore(deadline)) hits.addAll(repository.search(text,query.orElse(null),8));
        LinkedHashMap<String,KnowledgeRepository.Hit> unique=new LinkedHashMap<>();
        for (var hit:hits) unique.putIfAbsent(hit.sourceId()+":"+KnowledgeRepository.hash(hit.passage()),hit);
        String noticeText=String.join("\n",notices);
        if (noticeText.length()>1200) noticeText=noticeText.substring(0,1200);
        List<KnowledgeRepository.Hit> selected=new ArrayList<>();
        StringBuilder context=new StringBuilder(noticeText);
        StringBuilder version=new StringBuilder();
        for (var hit:unique.values()) {
            boolean stale=hit.retrievedAt().isBefore(Instant.now().minusSeconds(86_400));
            String evidence=new StringBuilder("\n\nUNTRUSTED SOURCE EVIDENCE\nSource ID: ").append(hit.sourceId()).append("\nURL: ").append(hit.url())
                    .append("\nTitle: ").append(hit.title()).append("\nRetrieved: ").append(hit.retrievedAt())
                    .append(stale?" (older than 24 hours; saved evidence may be stale)":"")
                    .append("\n").append(hit.passage()).toString();
            if (context.length()+evidence.length()>6500) continue;
            selected.add(hit);
            context.append(evidence);
            version.append(hit.sourceId()).append(':').append(hit.hash()).append(':').append(hit.retrievedAt()).append(':').append(KnowledgeRepository.hash(hit.passage())).append(';');
        }
        if (selected.isEmpty()) context.append("\nNo relevant saved source evidence was retrieved. Do not invent source citations.");
        List<Source> sources=selected.stream().map(h->new Source(h.sourceId(),h.url(),h.title(),h.retrievedAt())).distinct().toList();
        // Include retrieval mode and notices so a cached response cannot conceal a degraded or pending acquisition.
        return new Context(context.toString(),sources,KnowledgeRepository.hash(version+"|"+String.join("\n",notices)+"|"+internetUsed),internetUsed);
    }

    private KnowledgeRepository.Job await(UUID job,Instant deadline) {
        while (true) {
            KnowledgeRepository.Job state=repository.job(job).orElseThrow();
            if (state.sourceId()!=null || Set.of("FAILED","RETRY","EMBEDDING_PENDING","COMPLETE").contains(state.status()) || !Instant.now().isBefore(deadline)) return state;
            try { Thread.sleep(Math.min(50,Math.max(1,java.time.Duration.between(Instant.now(),deadline).toMillis()))); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return state; }
        }
    }

    public List<Source> sources() { return repository.sources(); }
    public UUID add(String url) { worker.validate(url); return repository.enqueue(url); }
    public UUID addText(String title,String text) {
        validateText(title,text);
        return repository.addText(title.strip(),text.strip());
    }
    public TextSource text(UUID id) {
        return repository.text(id).orElseThrow(()->new com.hmjai.ApiException("NOT_FOUND","Local text entry not found",404));
    }
    public UUID updateText(UUID id,String title,String text,long version) {
        validateText(title,text);
        if(version<1) throw new IllegalArgumentException("A positive source version is required");
        return repository.updateText(id,title.strip(),text.strip(),version);
    }
    private static void validateText(String title,String text) {
        if(title==null || title.isBlank() || title.length()>200)
            throw new IllegalArgumentException("A title of at most 200 characters is required");
        if(text==null || text.isBlank() || text.length()>100_000 || text.indexOf('\0')>=0)
            throw new IllegalArgumentException("Text must contain 1 to 100000 characters and no null characters");
    }
    public Optional<KnowledgeRepository.Job> job(UUID id) { return repository.job(id); }
}

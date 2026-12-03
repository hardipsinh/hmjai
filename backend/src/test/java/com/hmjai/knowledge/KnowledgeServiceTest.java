package com.hmjai.knowledge;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class KnowledgeServiceTest {
    @Test void offlineQuestionsNeverQueueOrFetchUrls() {
        KnowledgeRepository repository = mock(KnowledgeRepository.class);
        EmbeddingClient embeddings = mock(EmbeddingClient.class);
        KnowledgeWorker worker = mock(KnowledgeWorker.class);
        when(repository.search(anyString(), any(), anyInt())).thenReturn(List.of());
        KnowledgeService service = new KnowledgeService(repository, embeddings, worker);
        KnowledgeService.Context result = service.prepare("Read https://example.org/latest", false, Instant.now().plusSeconds(2));
        assertThat(result.internetUsed()).isFalse();
        assertThat(result.sources()).isEmpty();
        verify(repository, never()).enqueue(anyString());
        verifyNoInteractions(worker);
    }

    @Test void chunkerProducesBoundedOverlappingPassages() {
        String input = "alpha beta gamma ".repeat(500);
        List<String> chunks = KnowledgeRepository.chunk(input);
        assertThat(chunks).hasSizeGreaterThan(3);
        assertThat(chunks).allMatch(c -> c.length() <= 1_200 && !c.isBlank());
        assertThat(chunks.getFirst()).contains("alpha beta gamma");
    }

    @Test void boundedEvidenceOnlyCitesSourcesActuallyIncludedInContext() {
        KnowledgeRepository repository=mock(KnowledgeRepository.class);
        EmbeddingClient embeddings=mock(EmbeddingClient.class);
        KnowledgeWorker worker=mock(KnowledgeWorker.class);
        var hits=java.util.stream.IntStream.range(0,10).mapToObj(i->new KnowledgeRepository.Hit(UUID.randomUUID(),
                "https://example.org/"+i,"Source "+i,Instant.now(),"hash"+i,"a".repeat(1200),"PENDING")).toList();
        when(repository.search(anyString(),any(),anyInt())).thenReturn(hits);
        var context=new KnowledgeService(repository,embeddings,worker).prepare("alpha",false,Instant.now().plusSeconds(2));
        assertThat(context.text()).hasSizeLessThanOrEqualTo(6500);
        assertThat(context.sources()).isNotEmpty().hasSizeLessThan(10);
        assertThat(context.sources()).allMatch(source->context.text().contains(source.id().toString()));
    }
}

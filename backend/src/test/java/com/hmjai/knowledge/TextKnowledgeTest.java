package com.hmjai.knowledge;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TextKnowledgeTest {
    @Test void textDetailsAndVersionedUpdateShareTheExistingAdminLibraryApi() throws Exception {
        var service=mock(KnowledgeService.class);
        var id=UUID.randomUUID();var job=UUID.randomUUID();
        when(service.text(id)).thenReturn(new KnowledgeService.TextSource(id,"Policy","Annual leave is 18 days.",2,java.time.Instant.now()));
        when(service.updateText(id,"Policy","Annual leave is 21 days.",2)).thenReturn(job);
        var mvc=MockMvcBuilders.standaloneSetup(new KnowledgeController(service)).build();
        mvc.perform(get("/api/v1/knowledge/text/"+id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.text").value("Annual leave is 18 days.")).andExpect(jsonPath("$.version").value(2));
        mvc.perform(put("/api/v1/knowledge/text/"+id).contentType("application/json")
            .content("{\"title\":\"Policy\",\"text\":\"Annual leave is 21 days.\",\"version\":2}"))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.jobId").value(job.toString()));
        for(String content: new String[]{"{\"title\":\"Policy\",\"text\":\"Fact\"}","{\"title\":\"Policy\",\"text\":\" \",\"version\":2}"}) {
            mvc.perform(put("/api/v1/knowledge/text/"+id).contentType("application/json").content(content)).andExpect(status().isBadRequest());
        }
        when(service.updateText(id,"Policy","Annual leave is 21 days.",2))
            .thenThrow(new com.hmjai.ApiException("SOURCE_CONFLICT","Reload the entry",409));
        mvc.perform(put("/api/v1/knowledge/text/"+id).contentType("application/json")
            .content("{\"title\":\"Policy\",\"text\":\"Annual leave is 21 days.\",\"version\":2}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SOURCE_CONFLICT"));
    }

    @Test void textIsNormalizedAndStoredWithoutNetworkValidationOrFetching() {
        var repository=mock(KnowledgeRepository.class);
        var worker=mock(KnowledgeWorker.class);
        var embeddings=mock(EmbeddingClient.class);
        var job=UUID.randomUUID();
        when(repository.addText("Leave policy","Annual leave is 18 days.")).thenReturn(job);
        var service=new KnowledgeService(repository,embeddings,worker);
        assertThat(service.addText(" Leave policy "," Annual leave is 18 days. ")).isEqualTo(job);
        verify(repository).addText("Leave policy","Annual leave is 18 days.");
        verifyNoInteractions(worker,embeddings);
        assertThatThrownBy(()->service.addText(" ","Fact")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->service.addText("Policy"," ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->service.addText("Policy","x".repeat(100_001))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void textEndpointAcceptsBoundedTextAndRejectsEmptyOrOversizedContent() throws Exception {
        var service=mock(KnowledgeService.class);
        var job=UUID.randomUUID();
        when(service.addText("Policy","Annual leave is 18 days.")).thenReturn(job);
        var mvc=MockMvcBuilders.standaloneSetup(new KnowledgeController(service)).build();
        mvc.perform(post("/api/v1/knowledge/text").contentType("application/json")
                .content("{\"title\":\"Policy\",\"text\":\"Annual leave is 18 days.\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.jobId").value(job.toString()));
        for(String text: new String[]{"", " ", "x".repeat(100_001)}) {
            mvc.perform(post("/api/v1/knowledge/text").contentType("application/json")
                    .content("{\"title\":\"Policy\",\"text\":\""+text+"\"}"))
                    .andExpect(status().isBadRequest());
        }
        verify(service,times(1)).addText(anyString(),anyString());
    }
}

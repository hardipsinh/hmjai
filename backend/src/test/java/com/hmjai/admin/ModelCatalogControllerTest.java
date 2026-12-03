package com.hmjai.admin;

import com.hmjai.ApiErrors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.nio.file.Path;
import java.util.Map;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ModelCatalogControllerTest {
    @TempDir Path root;

    @Test void exposesBoundedCatalogAndReturnsBadRequestForUnapprovedDirectory() throws Exception {
        ModelCatalogTest.gguf(root.resolve("chat.gguf"),Map.of("general.architecture","qwen3","general.file_type",15L));
        var mvc=MockMvcBuilders.standaloneSetup(new ModelCatalogController(new ModelCatalog(root.toString())))
                .setControllerAdvice(new ApiErrors()).build();
        mvc.perform(get("/api/v1/admin/models/catalog"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.directory").value(root.toRealPath().toString()))
                .andExpect(jsonPath("$.roots[0]").value(root.toRealPath().toString()))
                .andExpect(jsonPath("$.models[0].role").value("CHAT"))
                .andExpect(jsonPath("$.models[0].quantization").value("Q4_K_M"))
                .andExpect(jsonPath("$.truncated").value(false));
        mvc.perform(get("/api/v1/admin/models/catalog").param("directory",root.getParent().toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_MODEL_DIRECTORY"));
    }
}

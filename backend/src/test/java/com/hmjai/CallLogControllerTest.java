package com.hmjai;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.hmjai.audit.*;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CallLogControllerTest {
  @Test void administrationCanListIncomingApiCalls() throws Exception {
    var controller=new ApiController(mock(AskService.class),mock(Store.class));
    try {
      var repository=mock(CallLogRepository.class);
      when(repository.list("","",null)).thenReturn(new CallLogRepository.Page(List.of(),null));
      MockMvcBuilders.standaloneSetup(controller,new CallLogController(repository)).build()
          .perform(get("/api/v1/admin/calls"))
          .andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray());
    } finally { controller.stop(); }
  }
}

package com.cazatech.payments.ai;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cazatech.payments.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The default configuration: app.ai.enabled is false, so nothing reaches the model. */
class AiDisabledIT extends IntegrationTest {

    @MockitoBean
    ChatModel chatModel;

    @Test
    void theEndpointSaysItIsDisabledAndNeverCallsTheModel() throws Exception {
        mvc.perform(post("/api/v1/reconciliations/00000000-0000-0000-0000-000000000000/items/1/explanation")
                        .header("X-API-Key", EXPLAIN_KEY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("AI explanations are disabled on this deployment (app.ai.enabled=false)"));
        verify(chatModel, never()).call(any(Prompt.class));
    }
}

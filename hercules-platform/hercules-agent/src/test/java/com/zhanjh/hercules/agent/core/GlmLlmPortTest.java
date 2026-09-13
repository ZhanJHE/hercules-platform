package com.zhanjh.hercules.agent.core;

import com.zhanjh.hercules.agent.config.AgentProperties;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import reactor.core.publisher.Flux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link GlmLlmPort} 计费闸门测试：额度用尽时返回固定降级提示且不触达 ChatClient；
 * 额度内正常流式输出并累计字符数。
 *
 * @author zhanjh
 */
class GlmLlmPortTest {

    /** 装配一个 ChatClient 全链 mock（builder→prompt→system/user→stream→content）。 */
    private ChatClient mockChatClient(Flux<String> content) {
        ChatClient client = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.StreamResponseSpec streamSpec = mock(ChatClient.StreamResponseSpec.class);
        when(client.prompt()).thenReturn(spec);
        when(spec.system(anyString())).thenReturn(spec);
        when(spec.user(anyString())).thenReturn(spec);
        when(spec.stream()).thenReturn(streamSpec);
        when(streamSpec.content()).thenReturn(content);
        return client;
    }

    private GlmLlmPort portWith(ChatClient client, AgentProperties props, LlmUsageBudget budget) {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(client);
        return new GlmLlmPort(builder, props, budget);
    }

    @Test
    void stream_额度用尽_返回降级文本且不触达API() {
        AgentProperties props = new AgentProperties();
        LlmUsageBudget budget = new LlmUsageBudget(props);
        budget.record(2_000_000);  // 一次性用尽（默认额度）
        ChatClient client = mockChatClient(Flux.just("不应出现"));
        GlmLlmPort port = portWith(client, props, budget);

        String text = port.complete("sys", "user");

        assertEquals(GlmLlmPort.BUDGET_EXHAUSTED_TEXT, text);
        verify(client, never()).prompt();
    }

    @Test
    void stream_额度内_正常输出并累计字符() {
        AgentProperties props = new AgentProperties();
        LlmUsageBudget budget = new LlmUsageBudget(props);
        ChatClient client = mockChatClient(Flux.just("你好，", "世界！"));
        GlmLlmPort port = portWith(client, props, budget);

        String text = port.complete("sys", "user");

        assertEquals("你好，世界！", text);
        assertEquals("你好，世界！".length(), budget.getConsumed());
    }
}

package com.zhanjh.hercules.agent.core;

import com.zhanjh.hercules.agent.config.AgentProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link LlmUsageBudget} 单测：累计计数 / 超限判定 / 0 不限 / 参数校验。
 *
 * @author zhanjh
 */
class LlmUsageBudgetTest {

    private LlmUsageBudget budget(long limit) {
        AgentProperties props = new AgentProperties();
        props.setUsageBudgetChars(limit);
        return new LlmUsageBudget(props);
    }

    @Test
    void record_累计正确() {
        LlmUsageBudget b = budget(1_000);
        b.record(120);
        b.record(80);
        assertEquals(200, b.getConsumed());
        assertFalse(b.exhausted());
    }

    @Test
    void exhausted_达到上限为真() {
        LlmUsageBudget b = budget(10);
        b.record(6);
        assertFalse(b.exhausted());
        b.record(4);
        assertTrue(b.exhausted());
    }

    @Test
    void exhausted_额度为0恒不限() {
        LlmUsageBudget b = budget(0);
        for (int i = 0; i < 100; i++) {
            b.record(10_000);
        }
        assertFalse(b.exhausted());
        assertEquals(1_000_000, b.getConsumed());
    }

    @Test
    void record_负数拒绝() {
        LlmUsageBudget b = budget(10);
        assertThrows(IllegalArgumentException.class, () -> b.record(-1));
    }

    @Test
    void setUsageBudgetChars_负数拒绝() {
        AgentProperties props = new AgentProperties();
        assertThrows(IllegalArgumentException.class, () -> props.setUsageBudgetChars(-1));
    }

    @Test
    void 默认额度为两百万字符() {
        AgentProperties props = new AgentProperties();
        assertEquals(2_000_000, props.getUsageBudgetChars());
    }
}

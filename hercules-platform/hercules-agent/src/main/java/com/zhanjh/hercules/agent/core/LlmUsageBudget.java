package com.zhanjh.hercules.agent.core;

import com.zhanjh.hercules.agent.config.AgentProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * LLM 累计输出额度控制（阶段 D 扩展，测试环境防失控计费）。
 *
 * <p>统计口径：累计进程内所有 LLM 调用返回的<b>输出字符数</b>（中文约 1 字符 ≈ 1 token，
 * 字符数是 token 量的保守下界估计，便于直观配置）。达到 {@code hercules.agent.usage-budget-chars}
 * 上限后 {@link #exhausted()} 返回 true，由 {@link GlmLlmPort} 停止触达 API 并返回固定降级提示；
 * 额度 0 表示不限（生产可置 0 关闭该闸门）。
 *
 * <p>线程安全性：{@link AtomicLong} 累加，支持并发对话；超限判定在调用前检查、调用后累加，
 * 单次超限是允许的（闸门不打断在途请求），下一轮请求起降级。
 *
 * @author zhanjh
 * @since 0.2.0
 */
@Component
public class LlmUsageBudget {

    /** 日志记录器（超限告警 + 配置提示）。 */
    private static final Logger log = LoggerFactory.getLogger(LlmUsageBudget.class);

    /** 编排配置（读取额度上限）。 */
    private final AgentProperties props;

    /** 已累计输出字符数。 */
    private final AtomicLong consumed = new AtomicLong();

    /** 超限告警只打一次（避免超限后每轮对话刷屏）。 */
    private final java.util.concurrent.atomic.AtomicBoolean warned = new java.util.concurrent.atomic.AtomicBoolean();

    public LlmUsageBudget(AgentProperties props) {
        this.props = props;
        if (props.getUsageBudgetChars() > 0) {
            log.info("[hercules-agent] LLM 累计输出额度已启用：{} 字符（超限后对话返回固定降级提示，不再触达 API）",
                    props.getUsageBudgetChars());
        }
    }

    /**
     * 判断额度是否已用尽（调用前检查）。
     *
     * @return true-已用尽，应停止调用 API；额度 0（不限）恒为 false
     */
    public boolean exhausted() {
        long budget = props.getUsageBudgetChars();
        if (budget <= 0) {
            return false;
        }
        boolean out = consumed.get() >= budget;
        if (out && warned.compareAndSet(false, true)) {
            log.warn("[hercules-agent] LLM 累计输出额度已用尽（{} >= {}），后续对话降级为固定提示；"
                    + "如需继续测试请调大 hercules.agent.usage-budget-chars 后重启", consumed.get(), budget);
        }
        return out;
    }

    /**
     * 记录一次输出（调用成功后累加，调用前 {@link #exhausted()} 判定）。
     *
     * @param chars 本次输出字符数，必须 >= 0
     */
    public void record(int chars) {
        if (chars < 0) {
            throw new IllegalArgumentException("输出字符数不允许为负数，实际值: " + chars);
        }
        consumed.addAndGet(chars);
    }

    /**
     * 读取已累计输出字符数（观测/指标用）。
     *
     * @return 已累计字符数
     */
    public long getConsumed() {
        return consumed.get();
    }

    /**
     * 读取额度上限（观测/指标用）。
     *
     * @return 上限字符数；0 表示不限
     */
    public long getBudget() {
        return props.getUsageBudgetChars();
    }
}

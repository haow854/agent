package com.javaee.agentservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Configuration
public class AgentRunPoolConfig {

    /**
     * 跑 Agent 任务的线程池。同时最多跑 {@code max-concurrent-tasks} 个，多出来的排队等空闲线程：
     * 流已经开着，排队时只收到心跳，轮到了再收到 {@code task_started}。
     *
     * <p>核心线程数等于最大线程数：队列无界，超过核心数的线程只在队列满时才会创建，
     * 所以最大线程数设得再大也用不上。队列无界也就不会触发拒绝策略。</p>
     */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor agentRunPool(
            @Value("${ai.agent.max-concurrent-tasks:4}") int maxConcurrentTasks) {
        AtomicInteger counter = new AtomicInteger();
        return new ThreadPoolExecutor(
                maxConcurrentTasks, maxConcurrentTasks,
                0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                runnable -> new Thread(runnable, "agent-run-" + counter.incrementAndGet()));
    }
}

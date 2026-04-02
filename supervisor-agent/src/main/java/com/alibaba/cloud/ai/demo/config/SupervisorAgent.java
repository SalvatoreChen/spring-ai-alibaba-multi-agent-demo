/*
 * Copyright 2025 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.cloud.ai.demo.config;

import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.KeyStrategyFactory;
import com.alibaba.cloud.ai.graph.agent.a2a.A2aRemoteAgent;
import com.alibaba.cloud.ai.graph.agent.a2a.AgentCardProvider;
import com.alibaba.cloud.ai.graph.agent.flow.agent.LlmRoutingAgent;
import com.alibaba.cloud.ai.graph.state.strategy.ReplaceStrategy;
import io.a2a.spec.AgentCard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.HashMap;
import java.util.List;

/**
 * 监督者智能体配置类 - SupervisorAgent
 * ============================================
 *
 * 【在系统架构中的位置】
 * Supervisor Agent 是整个多智能体系统的"入口点"和"协调器"：
 *
 *                    用户请求
 *                        │
 *                        ▼
 *            ┌─────────────────────┐
 *            │  Supervisor Agent  │  ◀── 监督者智能体（当前类）
 *            │    (调度中枢)       │
 *            └──────────┬──────────┘
 *                       │
 *        ┌──────────────┼──────────────┐
 *        │              │              │
 *        ▼              ▼              ▼
 *   ┌─────────┐   ┌──────────┐   ┌───────────┐
 *   │ Consult │   │  Order   │   │ Feedback  │
 *   │ Agent   │   │  Agent   │   │   Agent   │
 *   │ :10005  │   │  :10006  │   │   :10007  │
 *   └─────────┘   └──────────┘   └───────────┘
 *
 * 【核心原理】
 *
 * 1. LlmRoutingAgent 原理：
 *    LlmRoutingAgent 是基于 LLM进行路由决策的智能体。
 *
 *    【工作流程】
 *    用户请求 → LLM 分析意图 → 选择子智能体 → 调用子智能体 → 整合响应 → 返回结果
 *
 * 2. A2A（Agent-to-Agent）协议原理：
 *    A2A 是 Spring AI Alibaba 提供的智能体间通信协议。
 *    它定义了智能体之间如何：
 *    - 互相发现（通过 AgentCard）
 *    - 传递消息
 *    - 协调工作
 *
 *    【核心概念】
 *    - AgentCard：智能体的"名片"，包含名称、描述、地址等信息
 *    - AgentCardProvider：智能体卡片提供者，负责从 Nacos 发现可用的智能体
 *    - A2aRemoteAgent：远程智能体代理，通过 AgentCard 与远程智能体通信
 *
 * 3. 多智能体协作原理：
 *    Supervisor 通过以下步骤实现多智能体协作：
 *    - 从 AgentCardProvider 获取所有子智能体的卡片信息
 *    - 为每个子智能体创建 A2aRemoteAgent 实例
 *    - 将这些远程代理注册到 LlmRoutingAgent
 *    - LLM 决定在运行时调用哪个子智能体
 *
 *
 */
@Configuration
public class SupervisorAgent {

    private static final Logger logger = LoggerFactory.getLogger(SupervisorAgent.class);

    @Autowired
    private SupervisorAgentPromptConfig promptConfig;

    /**
     * 核心方法：创建监督者智能体 Bean
     *  AgentCardProvider agentCardProvider
     *    - 由 spring-ai-alibaba-starter-a2a-registry 自动配置
     *    - 从 Nacos 获取所有已注册的 AgentCard 信息
     *
     *    【AgentCardProvider 原理】
     *    - 当应用启动时，会从 Nacos 获取所有 AgentCard
     *    - getAgentCard(name) 方法根据名称查找特定的 AgentCard
     *    - 如果找到，返回包含服务地址和元数据的 AgentCardResolution
     *
     * 【代码流程】
     * 1. 配置状态策略工厂
     * 2. 发现并创建所有子智能体代理
     * 3. 构建 LlmRoutingAgent
     * 4. 返回智能体实例
     */
    @Bean
    public LlmRoutingAgent supervisorAgentBean(ChatModel chatModel,
                                               @Qualifier("nacosAgentCardProvider") @Autowired
                                               AgentCardProvider agentCardProvider) throws Exception {
        logger.info("agent card provider: {}", agentCardProvider);


        KeyStrategyFactory stateFactory = () -> {
            HashMap<String, KeyStrategy> keyStrategyHashMap = new HashMap<>();

            // input 键：用户输入，使用替换策略
            keyStrategyHashMap.put("input", new ReplaceStrategy());

            // chat_id 键：会话 ID，每次应该使用新值
            keyStrategyHashMap.put("chat_id", new ReplaceStrategy());

            // user_id 键：用户 ID，每次应该使用新值
            keyStrategyHashMap.put("user_id", new ReplaceStrategy());

            // messages 键：对话历史，使用替换避免内存增长
            keyStrategyHashMap.put("messages", new ReplaceStrategy());

            return keyStrategyHashMap;
        };

        /**
         * 步骤 3: 发现并创建子智能体代理
         * 从 AgentCardProvider 获取子智能体的信息，并创建 A2aRemoteAgent 实例。
         *
         * 【A2aRemoteAgent 原理】
         * A2aRemoteAgent 是远程智能体的代理类，它：
         * - 持有 AgentCardProvider 的引用，用于服务发现
         * - 持有所需调用的远程智能体的名称
         * - 当需要调用时，通过 AgentCardProvider 获取服务地址
         * - 通过 HTTP 协议向远程智能体发送请求
         *
         * 【为什么需要为每个子智能体创建代理】
         * - 远程调用需要知道目标地址
         * - AgentCardProvider 提供了服务发现能力
         * - A2aRemoteAgent 将这个能力封装为可调用的代理对象
         */

        AgentCard consultAgentCard = agentCardProvider.getAgentCard("consult_agent").getAgentCard();

        // 记录获取结果
        if (consultAgentCard != null) {
            logger.info("consult agent card info: {}", consultAgentCard);
        } else {
            // 如果找不到咨询智能体，记录警告
            logger.warn("consult agent card not found!");
        }

        // 创建咨询智能体的远程代理
        // A2aRemoteAgent.builder() 使用构建器模式
        A2aRemoteAgent consultAgent = A2aRemoteAgent.builder()
                // 设置智能体名称，必须与子智能体注册时的名称一致
                .name("consult_agent")
                // 设置卡片提供者，用于服务发现
                .agentCardProvider(agentCardProvider)
                // 设置描述，帮助 LLM 理解这个智能体能做什么
                .description("处理奶茶相关产品、活动等咨询问题")
                // 完成构建
                .build();


        AgentCard feedbackAgentCard = agentCardProvider.getAgentCard("feedback_agent").getAgentCard();

        if (feedbackAgentCard != null) {
            logger.info("feedback agent card info: {}", feedbackAgentCard);
        } else {
            logger.warn("feedback agent card not found!");
        }

        // 创建反馈智能体的远程代理
        A2aRemoteAgent feedbackAgent = A2aRemoteAgent.builder()
                .name("feedback_agent")
                .agentCardProvider(agentCardProvider)
                .description("云边奶茶铺反馈处理助手")
                .build();

        AgentCard orderAgentCard = agentCardProvider.getAgentCard("order_agent").getAgentCard();

        if (orderAgentCard != null) {
            logger.info("order agent card info: {}", orderAgentCard);
        } else {
            logger.warn("order agent card not found!");
        }

        // 创建订单智能体的远程代理
        A2aRemoteAgent orderAgent = A2aRemoteAgent.builder()
                .name("order_agent")
                .agentCardProvider(agentCardProvider)
                .description("云边奶茶铺智能订单处理助手")
                .build();

        logger.info("supervisor_agent initialized with A2A client service");

        /**
         * 使用构建器模式创建 LlmRoutingAgent 实例。
             * return LlmRoutingAgent.builder()
             *
             * 【LlmRoutingAgent 特点】
             * - 与 ReactAgent 不同，不直接调用工具
             * - 通过 subAgents 配置的子智能体来处理任务
             * - LLM 决定调用哪个子智能体
             * - 支持流式输出和状态管理
             */
        try {
            return LlmRoutingAgent.builder()
                    /**
                     * 设置智能体名称。
                     * - 用于日志和监控
                     * - 用于服务注册（如果需要）
                     * - 用于 A2A 协议中的标识
                     */
                    .name("supervisor_agent")

                    /**
                     * 设置大语言模型。
                     * - 监督者智能体使用 LLM 进行路由决策
                     * - LLM 分析用户输入，决定调用哪个子智能体
                     * - 推荐使用较强的模型（如 qwen-plus 或 qwen-max）
                     */
                    .model(chatModel)

                    /**
                     * 设置状态管理策略。
                     * - 定义了状态键的更新方式
                     * - 控制内存使用
                     */
                    .state(stateFactory)

                    /**
                     * .description()
                     *
                     * 【作用】
                     * 设置智能体描述。
                     *
                     * 【描述的重要性】
                     * - 帮助 LLM 理解这个智能体的角色
                     * - 影响路由决策的准确性
                     * - 这里使用了 promptConfig 提供的详细提示词
                     */
                    .description(promptConfig.getSupervisorAgentInstruction())

                    /**
                     * .inputKey("input")
                     *
                     * 【作用】
                     * 指定输入数据的键名。
                     *
                     * 【输入数据结构】
                     * 期望的输入是一个 Map，包含：
                     * - input：用户输入的文本
                     * - chat_id：会话 ID（可选）
                     * - user_id：用户 ID（可选）
                     */
                    .inputKey("input")

                    /**
                     * .outputKey("messages")
                     *
                     * 【作用】
                     * 指定输出数据的键名。
                     *
                     * 【输出数据结构】
                     * 返回的 Map 包含：
                     * - messages：对话历史或响应消息
                     *
                     * 【与 OrderAgent 的区别】
                     * - SupervisorAgent：input → messages（将响应存入 messages）
                     * - OrderAgent：messages → messages（替换对话历史）
                     */
                    .outputKey("messages")

                    /**
                     *
                     * 【作用】
                     * 配置子智能体列表。
                     * - 子智能体列表告诉路由器有哪些处理器可用
                     * - LLM 会根据用户意图选择合适的子智能体
                     */
                    .subAgents(List.of(consultAgent, feedbackAgent, orderAgent))
                    .build();

        } catch (Exception e) {

            logger.error("Failed to create LlmRoutingAgent: {}", e.getMessage(), e);
            throw new RuntimeException("Failed to initialize supervisor agent", e);
        }
    }
}

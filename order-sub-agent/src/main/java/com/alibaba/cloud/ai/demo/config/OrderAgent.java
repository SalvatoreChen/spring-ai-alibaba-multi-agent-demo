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

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.KeyStrategyFactory;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.checkpoint.constant.SaverEnum;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.alibaba.cloud.ai.graph.checkpoint.savers.RedisSaver;
import com.alibaba.cloud.ai.graph.state.strategy.ReplaceStrategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.*;

/**
 * ============================================
 * 订单智能体配置类 - OrderAgent
 * ============================================
 *
 * 【作用】
 * 这是订单子智能体（Order Sub-Agent）的核心配置类，负责构建和管理订单智能体的生命周期。
 * 在多智能体系统中，这个智能体负责处理奶茶订单相关的业务逻辑，包括：
 *   - 订单创建（下单）
 *   - 订单查询（查看历史订单）
 *   - 订单修改
 *   - 基于用户记忆的智能推荐
 *
 * 【在系统中的位置】
 * 这个类是多智能体架构中的"子智能体"模块，它：
 *   - 被监督者智能体（Supervisor Agent）通过 A2A 协议调用
 *   - 通过 MCP 协议调用外部的订单服务和记忆服务
 *   - 使用阿里云通义千问（DashScope）作为大语言模型后端
 *
 * 【核心原理】
 * 1. ReactAgent 原理：
 *    ReactAgent 是基于 ReAct（Reasoning + Acting）模式的智能体实现。
 *    它结合了推理（Reasoning）和行动（Acting）两个阶段：
 *    - 推理阶段：大模型分析用户输入，理解用户意图
 *    - 行动阶段：调用合适的工具（Tools）来执行任务
 *    - 循环迭代：直到任务完成或达到最大迭代次数
 *
 * 2. 状态管理原理：
 *    - 使用 KeyStrategyFactory 管理状态更新策略
 *    - ReplaceStrategy 表示完全替换旧值
 *    - 这是为了避免对话历史无限增长
 *
 * 3. 工具调用原理：
 *    - MCP（Model Context Protocol）提供了标准化的工具调用接口
 *    - ToolCallbackProvider 是工具的提供者，负责发现和管理可用的工具
 *    - 智能体通过这些工具与外部系统交互（订单系统、记忆系统等）
 *
 * 【常用语法说明】
 * - @Configuration：Spring 容器配置类，Spring 会自动扫描并加载其中的 @Bean 方法
 * - @Bean：声明一个由 Spring 容器管理的 Bean 对象
 * - @Autowired：自动注入依赖的 Bean
 * - @Qualifier：指定注入特定名称的 Bean（解决多个同类型 Bean 的歧义问题）
 * - required = false：当找不到对应的 Bean 时不会抛出异常，注入 null
 */

/**
 * ============================================
 * 类级别配置
 * ============================================
 *
 * 【为什么使用 @Configuration】
 * @Configuration 是 Spring 提供的注解，用于声明这是一个配置类。
 * Spring 容器会扫描这个类，并执行其中的 @Bean 方法来注册 Bean。
 *
 * 【常见的替代方案】
 * - @Component：通用的组件注解，但 @Configuration 提供了更好的语义化
 * - @ComponentScan + @Bean：在 @Bean 方法中直接定义（较少使用）
 *
 * 【为什么不在主类上标注】
 * 主类（OrderSubAgentApplication）通常使用 @SpringBootApplication，
 * 它已经包含了 @Configuration 和 @ComponentScan，
 * 所以这个配置类可以独立存在，由主类自动扫描。
 */
@Configuration
public class OrderAgent {

    /**
     * ============================================
     * 日志记录器
     * ============================================
     *
     * 【作用】
     * 用于记录智能体运行过程中的关键信息，便于调试和问题排查。
     *
     * 【原理】
     * Slf4j 是 Java 日志门面，它提供了统一的日志 API，
     * 底层实现可以是 Logback、Log4j2 等。
     * LoggerFactory.getLogger() 通过传入的类来创建日志记录器。
     *
     * 【常用语法】
     * - logger.info("信息日志")：记录一般信息
     * - logger.debug("调试日志")：记录调试信息
     * - logger.warn("警告日志")：记录警告信息
     * - logger.error("错误日志")：记录错误信息
     *
     * 【为什么使用类作为参数】
     * 这样日志输出时会包含类名，便于定位日志来源。
     */
    private static final Logger logger = LoggerFactory.getLogger(OrderAgent.class);

    /**
     * ============================================
     * 提示词配置依赖
     * ============================================
     *
     * 【作用】
     * 注入提示词配置文件，用于为智能体提供系统提示词（System Prompt）。
     * 系统提示词定义了智能体的角色、职责和行为规则。
     *
     * 【原理】
     * - @Autowired 会自动从 Spring 容器中查找匹配类型的 Bean
     * - OrderAgentPromptConfig 类负责加载和管理提示词配置
     * - 提示词会被传给大模型，影响模型的输出行为
     *
     * 【为什么要注入而不是直接创建】
     * - 解耦合：配置和代码分离，便于修改和维护
     * - 可测试：可以注入模拟的配置进行测试
     * - 复用：同一个配置可以被多个智能体共享
     */
    @Autowired
    private OrderAgentPromptConfig promptConfig;

    /**
     * ============================================
     * 工具提供者引用
     * ============================================
     *
     * 【作用】
     * 保存 MCP 工具提供者的引用，用于后续的工具收集和管理。
     *
     * 【为什么要定义为成员变量】
     * - 虽然这里没有直接使用，但保留这个引用可以用于调试
     * - 可以在其他方法中访问工具提供者
     * - 便于扩展工具管理功能
     *
     * 【注意】
     * 这个变量没有使用 @Autowired 注解，
     * 而是在 @Bean 方法的参数中注入，
     * 然后赋值给这个成员变量。
     */
    ToolCallbackProvider toolsProvider;

    /**
     * ============================================
     * 核心方法：创建订单智能体 Bean
     * ============================================
     *
     * 【作用】
     * 这是整个配置类的核心方法，负责构建和配置 ReactAgent 实例。
     * 这个方法会被 Spring 容器调用，返回的智能体实例会被注册到容器中。
     *
     * 【为什么要使用 @Bean 注解】
     * - @Bean 用于告诉 Spring："这个方法的返回值应该被注册为一个 Bean"
     * - Bean 的名称默认是方法名（orderSubAgentBean）
     * - 其他地方可以通过名称或类型来引用这个智能体
     *
     * 【方法参数详解】
     *
     * 1. @Qualifier("dashscopeChatModel") ChatModel chatModel
     *    - 注入阿里云通义千问的聊天模型
     *    - @Qualifier 指定注入名称为 "dashscopeChatModel" 的 Bean
     *    - ChatModel 是 Spring AI 提供的聊天模型接口
     *    - DashScope 是阿里云的大模型服务，提供了 qwen 系列模型
     *
     *    【为什么使用 @Qualifier】
     *    - application.yml 中可能配置了多个 ChatModel（如 openai、dashscope）
     *    - @Qualifier 用于明确指定使用哪一个
     *    - 这是解决多实现类注入歧义的常用方式
     *
     * 2. @Autowired(required = false) @Qualifier("mcpToolCallbacks") ToolCallbackProvider toolsProvider
     *    - 注入通过 SSE 方式连接的 MCP 工具提供者
     *    - required = false 表示如果找不到这个 Bean，不要报错，注入 null
     *    - 这是可选依赖，使用防御性编程
     *
     *    【什么是 MCP SSE】
     *    - SSE（Server-Sent Events）是服务器推送技术
     *    - MCP 通过 SSE 协议提供工具调用接口
     *    - 这种方式适合实时性要求高的场景
     *
     * 3. @Autowired(required = false) @Qualifier("loadbalancedMcpSyncToolCallbacks") ToolCallbackProvider nacosToolsProvider
     *    - 注入通过 Nacos 发现的 MCP 工具提供者（带负载均衡）
     *    - 这个工具提供者是从 Nacos 注册中心动态获取的
     *    - loadbalanced 表示支持负载均衡调用
     *
     *    【为什么要两个工具提供者】
     *    - sseToolCallbacks：直接连接指定的 MCP 服务器
     *    - nacosToolsProvider：从 Nacos 发现的服务，支持负载均衡和高可用
     *    - 两种方式可以同时使用，互为补充
     *
     * 【异常处理】
     * 方法签名声明 throws Exception，表示这个方法可能抛出异常。
     * 这是因为 ReactAgent.builder().build() 可能会抛出初始化异常。
     *
     * 【为什么要保存工具提供者引用】
     * 将注入的工具提供者保存到成员变量中，便于后续使用和调试。
     * 虽然当前代码没有直接使用，但保留了扩展的可能性。
     */
    @Bean
    public ReactAgent orderSubAgentBean(
            // @Qualifier 注解：指定注入特定名称的 Bean
            // dashscopeChatModel：在 application.yml 中配置的通义千问聊天模型
            // 这个模型会被用于智能体的推理和对话生成
            @Qualifier("dashscopeChatModel") ChatModel chatModel,

            // required = false：当 Bean 不存在时注入 null，不抛出异常
            // 这是防御性编程，应对可选依赖的场景
            // mcpToolCallbacks：通过 SSE 方式连接的工具提供者
            @Autowired(required = false)
            @Qualifier("mcpToolCallbacks")
            ToolCallbackProvider toolsProvider,

            // loadbalancedMcpSyncToolCallbacks：从 Nacos 发现的支持负载均衡的工具提供者
            // Nacos 是阿里巴巴开源的服务发现和配置管理组件
            @Autowired(required = false)
            @Qualifier("loadbalancedMcpSyncToolCallbacks")
            ToolCallbackProvider nacosToolsProvider) throws Exception {

        // 将注入的工具提供者保存到成员变量（用于后续可能的使用和调试）
        this.toolsProvider = toolsProvider;

        /**
         * ============================================
         * 状态策略工厂配置
         * ============================================
         *
         * 【作用】
         * 定义智能体状态的管理策略。
         * 状态用于保存智能体运行过程中的上下文信息，如对话历史。
         *
         * 【原理】
         * - KeyStrategyFactory 是一个工厂接口，用于创建状态键策略
         * - 每个状态键可以有不同的更新策略
         * - 策略决定了当状态更新时如何处理旧值
         *
         * 【ReplaceStrategy 策略】
         * - 完全替换策略：新值直接替换旧值
         * - 优点：简单，不会累积无用数据
         * - 适用场景：对于 "messages" 这种对话历史，使用 Replace 避免无限增长
         *
         * 【Lambda 表达式语法】
         * KeyStrategyFactory 是一个函数式接口，可以使用 Lambda 表达式简化实现：
         * () -> { ... } 实现了 factory() 方法
         *
         * 【为什么 messages 使用 ReplaceStrategy】
         * - 对话历史会随着交互不断增长
         * - 如果使用追加策略，内存会持续增长
         * - Replace 策略在每个节点处理完后用新值替换旧值，控制内存使用
         */
        KeyStrategyFactory stateFactory = () -> {
            // 使用 HashMap 存储状态键到策略的映射
            HashMap<String, KeyStrategy> keyStrategyHashMap = new HashMap<>();

            // "messages" 键使用 ReplaceStrategy：完全替换旧值
            keyStrategyHashMap.put("messages", new ReplaceStrategy());

            return keyStrategyHashMap;
        };

        /**
         * ============================================
         * 工具收集
         * ============================================
         *
         * 【作用】
         * 收集所有可用的 MCP 工具，组合成一个列表供智能体使用。
         *
         * 【原理】
         * - ToolCallback 是工具调用的抽象表示
         * - ToolCallbackProvider 是工具的提供者，可以是多个
         * - 每个提供者可能提供多个工具
         *
         * 【为什么要收集工具】
         * - 不同的来源提供的工具需要统一管理
         * - 智能体需要知道有哪些工具可用
         * - 组合多个来源的工具，扩展智能体能力
         *
         * 【工具来源】
         * 1. mcpToolCallbacks（SSE 方式）
         * 2. nacosToolsProvider（Nacos 方式，带负载均衡）
         *
         * 【代码解析】
         * for (ToolCallback toolCallback : toolsProvider.getToolCallbacks())
         * - 遍历工具提供者提供的所有工具
         * - toolsProvider.getToolCallbacks() 返回 List<ToolCallback>
         * - 将每个工具添加到 tools 列表中
         */
        // 创建工具列表
        List<ToolCallback> tools = new ArrayList<>();

        // 从 SSE 工具提供者收集工具（如果存在）
        if (toolsProvider != null) {
            for (ToolCallback toolCallback : toolsProvider.getToolCallbacks()) {
                // 记录日志，便于调试和监控
                logger.info("order_agent add tool from sse: " + toolCallback.getToolDefinition().name());
                // 添加到工具列表
                tools.add(toolCallback);
            }
        }

        // 从 Nacos 工具提供者收集工具（如果存在）
        if (nacosToolsProvider != null) {
            for (ToolCallback toolCallback : nacosToolsProvider.getToolCallbacks()) {
                logger.info("order_agent add tool from nacos: " + toolCallback.getToolDefinition().name());
                tools.add(toolCallback);
            }
        }

        /**
         * ============================================
         * 检查点配置（已注释）
         * ============================================
         *
         * 【作用】
         * 配置智能体的状态持久化和恢复机制。
         * 当智能体需要长时间运行或需要断点续传时非常有用。
         *
         * 【SaverConfig 配置】
         * - 用于指定状态持久化的方式和存储后端
         * - MemorySaver：内存存储，重启后丢失
         * - RedisSaver：Redis 存储，支持分布式和持久化
         *
         * 【CompileConfig 编译配置】
         * - 将 SaverConfig 注册到编译配置中
         * - 用于图的编译和执行
         *
         * 【为什么要注释掉】
         * 当前 Demo 使用内存模式，不需要持久化功能。
         * 在生产环境中可以根据需要启用。
         *
         * 【使用示例（启用 Redis 持久化）】
         * var saver = new RedisSaver();
         * var compileConfig = CompileConfig.builder()
         *     .saverConfig(SaverConfig.builder()
         *         .register(SaverEnum.REDIS.getValue(), saver)
         *         .build())
         *     .build();
         */
        // var saver = new RedisSaver();
        // var compileConfig = CompileConfig.builder()
        //     .saverConfig(SaverConfig.builder()
        //         .register(SaverEnum.REDIS.getValue(), saver)
        //         .build())
        //     .build();

        /**
         * ============================================
         * 构建 ReactAgent 智能体
         * ============================================
         *
         * 【作用】
         * 使用构建器模式（Builder Pattern）创建 ReactAgent 实例。
         * 构建器模式使得配置更加清晰和灵活。
         *
         * 【构建器方法详解】
         */

        // 记录最终的工具数量日志
        logger.info("order_agent add tools: " + tools.size());

        /**
         * return ReactAgent.builder()
         *
         * 【作用】
         * 获取 ReactAgent 的构建器。
         * ReactAgent 是基于 ReAct 模式的智能体实现。
         *
         * 【ReAct 模式原理】
         * ReAct = Reasoning + Acting
         * - 推理：大模型分析当前状态，理解任务
         * - 行动：选择并执行工具
         * - 观察：获取工具执行结果
         * - 循环：重复直到任务完成
         */
        return ReactAgent.builder()
                /**
                 * .name("order_agent")
                 *
                 * 【作用】
                 * 设置智能体的名称。
                 *
                 * 【为什么重要】
                 * - 在 A2A 协议中用于标识和发现智能体
                 * - 在 Nacos 中注册时作为服务名称
                 * - 日志和监控中用于标识智能体
                 */
                .name("order_agent")

                /**
                 * .model(chatModel)
                 *
                 * 【作用】
                 * 设置智能体使用的大语言模型。
                 *
                 * 【原理】
                 * - ChatModel 是 Spring AI 提供的聊天模型接口
                 * - 这里注入的是 DashScopeChatModel（阿里云通义千问）
                 * - 智能体通过这个模型进行推理和生成回复
                 *
                 * 【常用模型】
                 * - qwen-plus：性价比高的中等规模模型
                 * - qwen-max：大规模模型，效果更好但成本更高
                 * - 配置在 application.yml 中通过 dashscope.chat.options.model 指定
                 */
                .model(chatModel)

                /**
                 * .state(stateFactory)
                 *
                 * 【作用】
                 * 设置智能体的状态管理策略。
                 *
                 * 【原理】
                 * - 状态用于保存智能体的上下文信息
                 * - KeyStrategyFactory 定义了不同状态键的更新策略
                 * - 智能体运行过程中会自动管理状态
                 *
                 * 【为什么要分离状态管理】
                 * - 不同场景需要不同的状态管理策略
                 * - 可以针对不同状态键使用不同策略
                 * - 提供灵活性和可扩展性
                 */
                .state(stateFactory)

                /**
                 * .description("奶茶订单相关业务处理...")
                 *
                 * 【作用】
                 * 设置智能体的描述信息。
                 *
                 * 【用途】
                 * - 用于在 A2A 协议中向其他智能体介绍自己
                 * - 帮助 Supervisor 智能体理解这个智能体的能力
                 * - 可以用于文档生成和监控
                 */
                .description("奶茶订单相关业务处理，支持基于用户记忆的智能推荐和下单")

                /**
                 * .instruction(promptConfig.getOrderAgentInstruction())
                 *
                 * 【作用】
                 * 设置智能体的系统提示词（System Prompt / Instruction）。
                 *
                 * 【原理】
                 * - 系统提示词定义了智能体的角色和职责
                 * - 在与模型交互时会被放在对话的开头
                 * - 影响模型的所有回复行为
                 *
                 * 【为什么要外部配置】
                 * - 提示词可能需要频繁调整
                 * - 外部配置便于管理和版本控制
                 * - 可以针对不同环境使用不同提示词
                 *
                 * 【提示词内容示例】
                 * promptConfig.getOrderAgentInstruction() 返回的内容包括：
                 * - 角色定义：你是什么（奶茶订单处理助手）
                 * - 职责定义：你做什么（订单相关业务）
                 * - 约束定义：你不能做什么
                 * - 工作流程：如何处理请求
                 */
                .instruction(promptConfig.getOrderAgentInstruction())

                /**
                 * .inputKey("messages")
                 *
                 * 【作用】
                 * 指定输入数据的键名。
                 *
                 * 【原理】
                 * - 智能体接收的输入是一个 Map<String, Object>
                 * - inputKey 指定从哪个键获取用户输入
                 * - 这里的 "messages" 表示从 messages 键获取对话历史
                 */
                .inputKey("messages")

                /**
                 * .outputKey("messages")
                 *
                 * 【作用】
                 * 指定输出数据的键名。
                 *
                 * 【原理】
                 * - 智能体的输出也是一个 Map<String, Object>
                 * - outputKey 指定结果存放在哪个键
                 * - 这里设置为 "messages"，与 inputKey 相同
                 * - 表示新的对话历史会替换旧的
                 *
                 * 【为什么要输入输出用同一个键】
                 * - 对话场景中，新的回复需要追加到历史中
                 * - 使用 ReplaceStrategy 会直接替换
                 * - 这样可以控制状态大小
                 */
                .outputKey("messages")

                /**
                 * .tools(tools)
                 *
                 * 【作用】
                 * 为智能体注册可用的工具。
                 *
                 * 【原理】
                 * - 工具是智能体与外部系统交互的桥梁
                 * - 通过工具调用，智能体可以执行实际操作
                 * - MCP 协议提供了标准化的工具定义和调用方式
                 *
                 * 【工具类型】
                 * 1. 订单相关工具（MCP Server 提供）：
                 *    - order-create-order-with-user：创建订单
                 *    - order-get-orders-by-user：查询用户订单
                 *    - order-check-stock：检查库存
                 *
                 * 2. 记忆相关工具（MCP Server 提供）：
                 *    - memory-store：存储用户偏好
                 *    - memory-search：搜索用户偏好
                 *
                 * 【为什么需要多个工具】
                 * - 不同工具提供不同的能力
                 * - 工具组合扩展了智能体的功能
                 * - 通过 MCP 协议解耦，工具可以独立部署
                 */
                .tools(tools)

                /**
                 * .build()
                 *
                 * 【作用】
                 * 完成构建过程，创建 ReactAgent 实例。
                 *
                 * 【原理】
                 * - build() 是构建器模式的结束方法
                 * - 内部会验证所有必要参数
                 * - 创建并返回配置好的智能体实例
                 *
                 * 【为什么会抛出异常】
                 * - 如果必填参数没有设置，会抛出异常
                 * - 如果参数值不合法，会抛出异常
                 * - 如果底层服务不可用，可能抛出异常
                 */
                .build();
    }
}

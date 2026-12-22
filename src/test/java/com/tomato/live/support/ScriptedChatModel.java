package com.tomato.live.support;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

/**
 * A stand-in for Gemini: on the first turn it asks for {@code toolsToCall}, and once their results come back it
 * answers with {@code answer} applied to them (tool name to JSON result). Records what it was offered and given.
 */
public final class ScriptedChatModel implements ChatModel {

    public final List<String> offeredTools = new CopyOnWriteArrayList<>();
    public final List<String> executedTools = new CopyOnWriteArrayList<>();
    public final List<String> systemPrompts = new CopyOnWriteArrayList<>();
    public final Map<String, String> toolResults = new java.util.concurrent.ConcurrentHashMap<>();

    private final List<String> toolsToCall;
    private final Function<Map<String, String>, String> answer;
    private final RuntimeException failure;
    private final Duration delay;

    private ScriptedChatModel(List<String> toolsToCall, Function<Map<String, String>, String> answer,
            RuntimeException failure, Duration delay) {
        this.toolsToCall = List.copyOf(toolsToCall);
        this.answer = answer;
        this.failure = failure;
        this.delay = delay;
    }

    public static ScriptedChatModel calling(List<String> tools, Function<Map<String, String>, String> answer) {
        return new ScriptedChatModel(tools, answer, null, Duration.ZERO);
    }

    public static ScriptedChatModel answering(String text) {
        return calling(List.of(), results -> text);
    }

    public static ScriptedChatModel failing(RuntimeException failure) {
        return new ScriptedChatModel(List.of(), results -> "unused", failure, Duration.ZERO);
    }

    public static ScriptedChatModel slow(Duration delay) {
        return new ScriptedChatModel(List.of(), results -> "Your order is on its way.", null, delay);
    }

    @Override
    public ChatOptions getOptions() {
        return ToolCallingChatOptions.builder().build();
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        if (failure != null) {
            throw failure;
        }
        sleep();
        if (prompt.getOptions() instanceof ToolCallingChatOptions options && offeredTools.isEmpty()) {
            options.getToolCallbacks().forEach(t -> offeredTools.add(t.getToolDefinition().name()));
        }
        Map<String, String> results = new LinkedHashMap<>();
        for (Message message : prompt.getInstructions()) {
            if (message instanceof ToolResponseMessage tools) {
                tools.getResponses().forEach(r -> results.put(r.name(), r.responseData()));
            } else if (message.getMessageType() == org.springframework.ai.chat.messages.MessageType.SYSTEM) {
                systemPrompts.add(message.getText());
            }
        }
        if (results.isEmpty() && !toolsToCall.isEmpty()) {
            List<ToolCall> calls = toolsToCall.stream()
                    .map(name -> new ToolCall("call-" + name, "function", name, "{}"))
                    .toList();
            return reply(AssistantMessage.builder().content("").toolCalls(calls).build());
        }
        executedTools.addAll(results.keySet());
        toolResults.putAll(results);
        return reply(new AssistantMessage(answer.apply(Map.copyOf(results))));
    }

    private void sleep() {
        if (delay.isZero()) {
            return;
        }
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    private static ChatResponse reply(AssistantMessage message) {
        return new ChatResponse(List.of(new Generation(message)));
    }
}

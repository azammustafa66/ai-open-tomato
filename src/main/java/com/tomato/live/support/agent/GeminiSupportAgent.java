package com.tomato.live.support.agent;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;

/**
 * Asks the model, which answers by calling the order's tools. Runs on its own virtual thread with a hard time
 * limit, so a slow model costs the caller at most {@code timeout}; it never runs inside a transaction.
 */
public class GeminiSupportAgent implements AutoCloseable {

    static final String SYSTEM_PROMPT = """
            You are the customer support assistant of a food delivery service.
            Answer only from tool output: call get_order_status first, then the other tools you need.
            Never state a status the tools did not return, and never guess times, names or reasons.
            If the tools do not answer the question, say you cannot tell and offer what you do know.
            Reply in at most three short, friendly sentences of plain text.""";

    private final ChatClient client;
    private final Duration timeout;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public GeminiSupportAgent(ChatModel model, Duration timeout) {
        this.client = ChatClient.create(model);
        this.timeout = timeout;
    }

    /** The model's answer. Throws when the model fails, returns nothing, or takes longer than the timeout. */
    public String answer(String question, SupportTools tools) {
        Future<String> call = executor.submit(() -> client.prompt()
                .system(SYSTEM_PROMPT)
                .user(question)
                .tools(tools)
                .call()
                .content());
        try {
            String text = call.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (text == null || text.isBlank()) {
                throw new IllegalStateException("The model returned no answer");
            }
            return text.strip();
        } catch (TimeoutException e) {
            call.cancel(true);
            throw new IllegalStateException("The model took longer than " + timeout, e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("The model call failed", e.getCause());
        } catch (InterruptedException e) {
            call.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the model", e);
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}

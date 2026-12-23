package com.shopmcp.notification.web;

import io.micrometer.context.ContextRegistry;
import org.slf4j.MDC;
import reactor.core.publisher.Hooks;

public class CorrelationContextPropagation {

    public CorrelationContextPropagation() {
        ContextRegistry.getInstance().registerThreadLocalAccessor(CorrelationId.CONTEXT_KEY,
                () -> MDC.get(CorrelationId.MDC_KEY),
                value -> MDC.put(CorrelationId.MDC_KEY, value),
                () -> MDC.remove(CorrelationId.MDC_KEY));
        Hooks.enableAutomaticContextPropagation();
    }
}

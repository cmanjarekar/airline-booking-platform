package dev.chetan.airline.order;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.springframework.stereotype.Component;

/**
 * Work that waits in a database table loses its place in the trace. Saving the trace's id with the row and picking it
 * up again later keeps one customer request as one trace, from the HTTP call to the ticket.
 */
@Component
class Traces {

    private final Tracer tracer;

    Traces(Tracer tracer) {
        this.tracer = tracer;
    }

    /** The current position in the W3C traceparent format, or null if nothing is being traced. */
    String current() {
        Span span = tracer.currentSpan();
        if (span == null || span.context().traceId().isBlank()) {
            return null;
        }
        TraceContext context = span.context();
        return "00-" + context.traceId() + "-" + context.spanId() + "-"
                + (Boolean.TRUE.equals(context.sampled()) ? "01" : "00");
    }

    void continueFrom(String traceparent, String name, Runnable work) {
        if (traceparent == null) {
            work.run();
            return;
        }
        String[] parts = traceparent.split("-");
        TraceContext parent = tracer.traceContextBuilder()
                .traceId(parts[1]).spanId(parts[2]).sampled(parts[3].equals("01")).build();
        Span span = tracer.spanBuilder().setParent(parent).name(name).start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            work.run();
        } finally {
            span.end();
        }
    }
}

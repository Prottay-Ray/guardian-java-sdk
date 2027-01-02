package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

// Decision 10 has the reasons.
public record RequestDecision(List<FlowResult> results) {

    public static final String DEFECT = "Guardian has a defect";

    // The request still belongs to the same flows, but no run can follow it. Those that check nothing are left out.
    public RequestDecision afterDefect() {
        return new RequestDecision(results.stream()
                .map(FlowResult::flow)
                .filter(flow -> flow.enforcementMode() != EnforcementMode.CONTEXT_ONLY)
                .map(flow -> FlowResult.unavailable(flow, DEFECT))
                .toList());
    }

    // Only enforced flows can block a request.
    public Optional<Verdict> blockedWith() {
        List<Verdict> verdicts = problems().stream()
                .filter(FlowResult::isEnforced)
                .map(FlowResult::verdict)
                .toList();
        return Stream.of(
                        Verdict.VIOLATION,
                        Verdict.BODY_TOO_LARGE,
                        Verdict.BUSY,
                        Verdict.LOOKUP_REFUSED,
                        Verdict.UNAVAILABLE,
                        Verdict.RUN_OUTDATED,
                        Verdict.RUN_NOT_FOUND)
                .filter(verdicts::contains)
                .findFirst()
                // Otherwise the answer would show whether the lookup of another flow found a run.
                .map(verdict -> verdict == Verdict.LOOKUP_REFUSED && verdicts.contains(Verdict.RUN_OUTDATED)
                        ? Verdict.RUN_OUTDATED
                        : verdict);
    }

    // Those that block the request, or would if they were enforced.
    public List<FlowResult> problems() {
        return results.stream()
                .filter(result -> result.verdict() != Verdict.ALLOWED)
                .filter(result -> result.flow().enforcementMode() != EnforcementMode.CONTEXT_ONLY)
                .filter(result -> results.stream().noneMatch(other -> other.standsInFor(result)))
                .toList();
    }

    // The runs that move on when the handler succeeds.
    public List<FlowResult> executions() {
        return blockedWith().isPresent()
                ? List.of()
                : results.stream().filter(result -> result.execution() != null).toList();
    }
}

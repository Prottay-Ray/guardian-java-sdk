package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/** Combines what several flows say about one request. Decision 10 has the reasons. */
public record RequestDecision(List<FlowResult> results) {

    /** Why the request is blocked. Only enforced flows can block it. */
    public Optional<Verdict> blockedWith() {
        List<Verdict> verdicts = results.stream()
                .filter(FlowResult::isEnforced)
                .map(FlowResult::verdict)
                .toList();
        return Stream.of(
                        Verdict.VIOLATION,
                        Verdict.BODY_TOO_LARGE,
                        Verdict.BUSY,
                        Verdict.LOOKUP_REFUSED,
                        Verdict.UNAVAILABLE)
                .filter(verdicts::contains)
                .findFirst()
                // Another flow with a run says enough. The user is just not in this one.
                .or(() -> verdicts.contains(Verdict.RUN_NOT_FOUND) && !verdicts.contains(Verdict.ALLOWED)
                        ? Optional.of(Verdict.RUN_NOT_FOUND)
                        : Optional.empty());
    }

    /** The results that somebody should hear about: those that block the request, or would if they were enforced. */
    public List<FlowResult> problems() {
        List<FlowResult> checked = results.stream()
                .filter(result -> result.flow().enforcementMode() != EnforcementMode.DISABLED)
                .toList();
        boolean belongsToRun = checked.stream().anyMatch(result -> !result.isMissingRun());
        boolean isBlocked = blockedWith().equals(Optional.of(Verdict.RUN_NOT_FOUND));
        return checked.stream()
                .filter(result -> result.verdict() != Verdict.ALLOWED)
                .filter(result -> !result.isMissingRun() || !belongsToRun || result.isEnforced() && isBlocked)
                .toList();
    }

    /** The runs that move on when the handler succeeds. */
    public List<FlowResult> executions() {
        return blockedWith().isPresent()
                ? List.of()
                : results.stream().filter(result -> result.execution() != null).toList();
    }
}

package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationSource;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import java.util.List;
import java.util.Set;

final class UserFlows {

    private final ConfigurationSource source;

    UserFlows(ConfigurationSource source) {
        this.source = source;
    }

    // An empty name means the only flow.
    Flow choose(String name) {
        List<Flow> flows = configuration().flows();
        List<String> names = flows.stream().map(Flow::name).toList();
        if (flows.isEmpty()) {
            throw new IllegalStateException(
                    "This test has no flows. Add @GuardianFlows(\"flows/booking.json\") with your own file to it");
        }
        if (name.isEmpty() && flows.size() > 1) {
            throw new IllegalStateException("This test has several flows. Choose one of " + names + ", as in user.in(\""
                    + names.get(0) + "\")");
        }
        return name.isEmpty()
                ? flows.get(0)
                : flows.stream()
                        .filter(flow -> flow.name().equals(name))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException(
                                "There is no flow \"" + name + "\". This test has " + names));
    }

    FlowVersion version(Flow flow) {
        return flow.versionForNewRuns().orElseThrow();
    }

    // Throws when no run can be after the stage with these values.
    Stage requireRunAfter(Flow flow, String name, Set<String> values) {
        FlowVersion version = version(flow);
        Stage stage = version.stages().stream()
                .filter(candidate -> candidate.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "The flow \"" + flow.name() + "\" has no stage \"" + name + "\". Its stages are "
                                + version.stages().stream().map(Stage::name).toList()));
        if (stage.state() == null) {
            throw new IllegalArgumentException("A run ends with the last stage \"" + name
                    + "\", so nobody can be after it. A new user has no run either");
        }
        if (!version.contextPropagationEnabled() && !values.isEmpty()) {
            throw new IllegalArgumentException(
                    "The flow does not pass on any values, because contextPropagationEnabled is false in it");
        }
        Set<String> kept = stage.state().contextKeys();
        if (kept != null && !kept.containsAll(values)) {
            throw new IllegalArgumentException("Stage \"" + name + "\" only keeps the values " + kept
                    + ", so a run after it cannot have all of " + values);
        }
        return stage;
    }

    KeyScope scope() {
        Configuration configuration = configuration();
        return new KeyScope(configuration.environment().id(), configuration.audienceId());
    }

    private Configuration configuration() {
        return source.current().orElseThrow(() -> new IllegalStateException("The application has not started yet"));
    }
}

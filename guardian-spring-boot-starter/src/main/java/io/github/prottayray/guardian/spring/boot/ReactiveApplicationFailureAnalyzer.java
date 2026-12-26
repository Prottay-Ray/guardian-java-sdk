package io.github.prottayray.guardian.spring.boot;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

final class ReactiveApplicationFailureAnalyzer extends AbstractFailureAnalyzer<ReactiveApplicationException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, ReactiveApplicationException cause) {
        return new FailureAnalysis(
                "Guardian cannot protect this application, because it is a reactive one (Spring WebFlux). Guardian works"
                        + " only in Servlet applications (Spring MVC). None of its flows would be checked here.",
                "Use Spring MVC with spring-boot-starter-web, or spring-boot-starter-webmvc in Spring Boot 4. To run"
                        + " without Guardian, remove its starter or set guardian.enabled=false.",
                cause);
    }
}

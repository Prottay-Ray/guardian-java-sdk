package io.github.prottayray.guardian.spring.boot;

/** The application answers requests with WebFlux, where the filter of Guardian would never run. */
final class ReactiveApplicationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    ReactiveApplicationException() {
        super("Guardian protects only Servlet applications, and this one is reactive");
    }
}

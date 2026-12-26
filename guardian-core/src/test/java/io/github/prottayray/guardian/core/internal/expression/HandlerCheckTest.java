package io.github.prottayray.guardian.core.internal.expression;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HandlerCheckTest {

    private final ExpressionCompiler compiler = new ExpressionCompiler();

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
            request.path == '/trips' ; /trip
            request.path == '/trips' ; /trips/{id}
            request.path == '/trips/7/payment' ; /trips/{id}/payments
            request.method == 'PUT' && request.path == '/trips' ; /trips
            request.path == '/trips' && request.body.id == 1 ; /trip
            request.path == '/a' || request.path == '/b' ; /c
            request.path in ['/a', '/b'] ; /c
            request.method in ['PUT', 'DELETE'] ; /trips
            request.path.startsWith('/trips/') ; /trips
            request.path.startsWith('/trips/7/pay') ; /trips/{id}/cancel
            request.path.startsWith('/trips/7/pay') ; /trips/{id}
            request.path.matches('^/trips/[^/]+/payment$') ; /trips/{id}/payments
            request.path.matches('^/trips/[^/]+/payment$') ; /trips/{id}
            request.path.matches('^/a\\\\+b/[^/]+$') ; /a/{id}
            size(request.segments) == 3 ; /trips/{id}
            size(request.segments) == 1 ; /trips/{id}/**
            request.segments[0] == 'trips' ; /trip/{id}
            request.segments[2] == 'payment' ; /trips/{id}
            '/trips' == request.path ; /trip
            """)
    void whenNoRequestOfHandlerCanFulfilMatcher_thenItDoesNotFit(String matcher, String pattern)
            throws ExpressionException {
        assertThat(fits(matcher, pattern)).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
            request.path == '/trips' ; /trips
            request.path == '/trips' ; /trips/
            request.path == '/trips' ; trips
            request.path == '/trips' ; /TRIPS
            request.path == '/' ; ``
            request.path == '/trips/7/payment' ; /trips/{id}/payment
            request.path == '/trips/7/payment' ; /trips/{id:[0-9]{1,3}}/payment
            request.path == '/trips/7/payment' ; /trips/{id:[^/]+}/payment
            request.path == '/trips/7/payment' ; /trips/**
            request.path == '/trips/7/payment' ; /trips/{*rest}
            request.path == '/trips' ; /trips/**
            request.path == '/trips' ; /tr*
            request.path == '/trips.json' ; /trips
            request.path == '/trips/7/payment' ; /**/payment
            request.method == 'POST' && request.path == '/trips' ; /trips
            request.method == 'OPTIONS' && request.path == '/trips' ; /trips
            request.path == '/a' || request.path == '/trips' ; /trips
            !(request.path == '/trips') ; /trips
            request.path != '/trips' ; /trips
            request.path.startsWith('/trips/') ; /trips/{id}
            request.path.startsWith('/trips/') ; /trips/**
            request.path.startsWith('/tri') ; /trips
            request.path.startsWith('/') ; /trips
            request.path.endsWith('/payment') ; /trips
            request.path.matches('^/trips/[^/]+/payment$') ; /trips/{id}/payment
            request.path.matches('^/trips/[^/]+$') ; /trips/new
            request.path.matches('^/trips/[0-9]+$') ; /other
            request.path.matches('/payment') ; /other
            request.path.matches('^/a$|^/b$') ; /b
            request.path.matches('^/v1\\\\.0/[^/]+$') ; /v2/{id}
            size(request.segments) == 2 && request.segments[1] == '7' ; /trips/{id}
            size(request.segments) == 5 ; /trips/**
            request.segments[4] == 'x' ; /trips/**
            request.body.kind == 'trip' ; /other
            request.headers['x-kind'] == 'trip' ; /other
            request.path == request.query.path ; /other
            request.path in request.body.paths ; /other
            true ; /other
            """)
    void whenRequestOfHandlerCouldFulfilMatcher_thenItFits(String matcher, String pattern) throws ExpressionException {
        assertThat(fits(matcher, pattern)).isTrue();
    }

    @Test
    void whenHandlerIsBelowAnotherPath_thenItsPathIsLonger() throws ExpressionException {
        Expression matcher = compiler.compile(ExpressionKind.REQUEST_MATCHER, "request.path == '/api/trips/7'");
        HandledRequests handler = HandledRequests.of("/trips/{id}", Set.of());

        assertThat(matcher.canBeHandledBy(handler)).isFalse();
        assertThat(matcher.canBeHandledBy(handler.below(List.of("api")))).isTrue();
    }

    private boolean fits(String matcher, String pattern) throws ExpressionException {
        return compiler.compile(ExpressionKind.REQUEST_MATCHER, matcher)
                .canBeHandledBy(HandledRequests.of(pattern, Set.of("GET", "POST")));
    }
}

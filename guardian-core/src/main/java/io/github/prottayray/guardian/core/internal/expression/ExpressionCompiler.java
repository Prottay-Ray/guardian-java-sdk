package io.github.prottayray.guardian.core.internal.expression;

import dev.cel.common.CelAbstractSyntaxTree;
import dev.cel.common.CelIssue;
import dev.cel.common.CelOptions;
import dev.cel.common.CelValidationException;
import dev.cel.common.types.CelType;
import dev.cel.common.types.ListType;
import dev.cel.common.types.MapType;
import dev.cel.common.types.SimpleType;
import dev.cel.compiler.CelCompiler;
import dev.cel.compiler.CelCompilerBuilder;
import dev.cel.compiler.CelCompilerFactory;
import dev.cel.parser.CelStandardMacro;
import dev.cel.runtime.CelEvaluationException;
import dev.cel.runtime.CelRuntime;
import dev.cel.runtime.CelRuntimeFactory;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/*
 * Checks and compiles expressions with the same CEL version, functions and macros as guardian-server. Only one thread at a
 * time may use it.
 */
public final class ExpressionCompiler {

    // A second limit next to WorkLimit, which ends loops that read almost nothing.
    private static final int MAX_LOOP_ITERATIONS = 10_000;
    private static final CelOptions OPTIONS =
            CelOptions.current().comprehensionMaxIterations(MAX_LOOP_ITERATIONS).build();

    private final Map<ExpressionKind, CelCompiler> compilers = new EnumMap<>(ExpressionKind.class);
    private final CelRuntime runtime =
            CelRuntimeFactory.plannerRuntimeBuilder().setOptions(OPTIONS).build();

    public Expression compile(ExpressionKind kind, String source) throws ExpressionException {
        try {
            CelAbstractSyntaxTree tree = compilers
                    .computeIfAbsent(kind, ExpressionCompiler::createCompiler)
                    .compile(source)
                    .getAst();
            requireResult(kind, tree.getResultType());
            // Comes first, because it refuses patterns that are too large to be compiled.
            WorkLimit workLimit = new WorkLimit(tree.getExpr());
            CheckParts parts = kind.isCheck() ? CheckParts.of(tree) : CheckParts.none();
            return new Expression(tree, source, runtime.createProgram(tree), workLimit, parts);
        } catch (CelValidationException exception) {
            String problems =
                    exception.getErrors().stream().map(CelIssue::getMessage).collect(Collectors.joining(", "));
            throw new ExpressionException(problems, exception);
        } catch (CelEvaluationException exception) {
            throw new ExpressionException(String.valueOf(exception.getMessage()), exception);
        }
    }

    private static void requireResult(ExpressionKind kind, CelType type) throws ExpressionException {
        if (kind.isCondition() ? !type.equals(SimpleType.BOOL) : !isGroups(type)) {
            throw new ExpressionException("The expression must return "
                    + (kind.isCondition() ? "true or false" : "a map of group names to value lists")
                    + " but returns " + type.name());
        }
    }

    // The same rule as in ExpressionChecker of guardian-server.
    private static boolean isGroups(CelType type) {
        return type instanceof MapType map
                && Set.of(SimpleType.STRING, SimpleType.DYN).contains(map.keyType())
                && (map.valueType() instanceof ListType || map.valueType().equals(SimpleType.DYN));
    }

    private static CelCompiler createCompiler(ExpressionKind kind) {
        CelCompilerBuilder builder =
                CelCompilerFactory.standardCelCompilerBuilder().setStandardMacros(CelStandardMacro.STANDARD_MACROS);
        kind.variables().forEach(name -> builder.addVar(name, MapType.create(SimpleType.STRING, SimpleType.DYN)));
        if (kind.isCheck()) {
            // Without it, the log cannot show macros such as exists().
            builder.setOptions(
                    CelOptions.DEFAULT.toBuilder().populateMacroCalls(true).build());
        }
        return builder.build();
    }
}

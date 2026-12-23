package com.hl7ngs.core.graphql;

import com.hl7ngs.core.service.exception.DuplicateOrderConflictException;
import com.hl7ngs.core.service.exception.OrderConflictException;
import com.hl7ngs.core.service.exception.PhiViolationException;
import com.hl7ngs.core.service.exception.ResourceNotFoundException;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import jakarta.validation.ConstraintViolationException;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.graphql.execution.DataFetcherExceptionResolverAdapter;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.stereotype.Component;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;

@Component
public class GraphQlExceptionResolver extends DataFetcherExceptionResolverAdapter {

    @Override
    protected GraphQLError resolveToSingleError(Throwable ex, DataFetchingEnvironment env) {
        if (ex instanceof ResourceNotFoundException) {
            return buildError(ex.getMessage(), ErrorType.NOT_FOUND, "RESOURCE_NOT_FOUND", env);
        }
        if (ex instanceof DuplicateOrderConflictException) {
            return buildError(ex.getMessage(), ErrorType.BAD_REQUEST, "DUPLICATE_PLACER_ORDER_CONFLICT", env);
        }
        if (ex instanceof OrderConflictException) {
            return buildError(ex.getMessage(), ErrorType.BAD_REQUEST, "ORDER_CONFLICT", env);
        }
        if (ex instanceof OptimisticLockingFailureException) {
            return buildError(
                    "Concurrent order update conflict; please retry",
                    ErrorType.BAD_REQUEST,
                    "ORDER_CONFLICT",
                    env
            );
        }
        if (ex instanceof PhiViolationException) {
            return buildError(ex.getMessage(), ErrorType.BAD_REQUEST, "PHI_NOT_ALLOWED", env);
        }
        if (ex instanceof ConstraintViolationException cve) {
            String fields = cve.getConstraintViolations().stream()
                    .map(v -> v.getPropertyPath().toString())
                    .sorted()
                    .distinct()
                    .collect(Collectors.joining(", "));
            String message = fields.isEmpty()
                    ? "Input validation failed"
                    : "Input validation failed on field(s): " + fields;
            return buildError(message, ErrorType.BAD_REQUEST, "VALIDATION_ERROR", env);
        }
        if (ex instanceof BindException be) {
            String fields = be.getFieldErrors().stream()
                    .map(FieldError::getField)
                    .sorted()
                    .distinct()
                    .collect(Collectors.joining(", "));
            String message = fields.isEmpty()
                    ? "Input binding failed"
                    : "Input binding failed on field(s): " + fields;
            return buildError(message, ErrorType.BAD_REQUEST, "VALIDATION_ERROR", env);
        }
        if (ex instanceof IllegalArgumentException) {
            return buildError("Invalid request argument", ErrorType.BAD_REQUEST, "VALIDATION_ERROR", env);
        }
        return null;
    }

    private static GraphQLError buildError(
            String message,
            ErrorType errorType,
            String code,
            DataFetchingEnvironment env
    ) {
        return GraphqlErrorBuilder.newError(env)
                .errorType(errorType)
                .message(message)
                .extensions(Map.of("code", code))
                .build();
    }
}

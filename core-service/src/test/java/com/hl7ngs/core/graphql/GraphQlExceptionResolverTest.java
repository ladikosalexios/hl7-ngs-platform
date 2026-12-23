package com.hl7ngs.core.graphql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import graphql.GraphQLError;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.language.Field;
import graphql.schema.DataFetchingEnvironment;
import org.junit.jupiter.api.Test;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;

class GraphQlExceptionResolverTest {

    @Test
    void bindExceptionNeverEchoesRejectedPhiValue() {
        GraphQlExceptionResolver resolver = new GraphQlExceptionResolver();

        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "upsertPatientInput");
        bindingResult.addError(new FieldError(
                "upsertPatientInput",
                "givenName",
                "SecretPatientPhiValue",
                false,
                null,
                null,
                "must not be invalid"
        ));
        BindException bindException = new BindException(bindingResult);

        DataFetchingEnvironment env = mock(DataFetchingEnvironment.class);
        ExecutionStepInfo stepInfo = mock(ExecutionStepInfo.class);
        when(env.getField()).thenReturn(Field.newField("upsertPatient").build());
        when(env.getExecutionStepInfo()).thenReturn(stepInfo);
        when(stepInfo.getPath()).thenReturn(ResultPath.rootPath());

        GraphQLError error = resolver.resolveToSingleError(bindException, env);

        assertThat(error).isNotNull();
        assertThat(error.getMessage()).isEqualTo("Input binding failed on field(s): givenName");
        assertThat(error.getMessage()).doesNotContain("SecretPatientPhiValue");
        assertThat(error.getExtensions()).containsEntry("code", "VALIDATION_ERROR");
    }
}

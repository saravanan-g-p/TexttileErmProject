package com.saravanan.erp.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class EntityTagsTest {

    @Test
    void tagIsTheQuotedVersion() {
        assertThat(EntityTags.of(0)).isEqualTo("\"0\"");
        assertThat(EntityTags.of(42)).isEqualTo("\"42\"");
    }

    @Test
    void readsTheVersionBack() {
        assertThat(EntityTags.requireVersion("\"42\"")).isEqualTo(42);
        assertThat(EntityTags.requireVersion("  \"7\" ")).isEqualTo(7);
    }

    @Test
    void missingHeaderIsPreconditionRequired() {
        assertProblem(() -> EntityTags.requireVersion(null), HttpStatus.PRECONDITION_REQUIRED, EntityTags.PRECONDITION_REQUIRED);
        assertProblem(() -> EntityTags.requireVersion(" "), HttpStatus.PRECONDITION_REQUIRED, EntityTags.PRECONDITION_REQUIRED);
    }

    @Test
    void weakListWildcardAndOverflowingTagsAreRefused() {
        for (String value : new String[] {"W/\"1\"", "\"1\", \"2\"", "*", "1", "\"-1\"", "\"99999999999\""}) {
            assertProblem(() -> EntityTags.requireVersion(value), HttpStatus.PRECONDITION_FAILED, EntityTags.VERSION_MISMATCH);
        }
    }

    @Test
    void staleVersionIsPreconditionFailed() {
        EntityTags.check("\"3\"", 3);
        assertProblem(() -> EntityTags.check("\"2\"", 3), HttpStatus.PRECONDITION_FAILED, EntityTags.VERSION_MISMATCH);
    }

    private static void assertProblem(Runnable call, HttpStatus status, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(status);
            assertThat(e.code()).isEqualTo(code);
        });
    }
}

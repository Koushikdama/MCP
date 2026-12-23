package com.shopmcp.notification.dto.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shopmcp.notification.exception.ValidationException;
import com.shopmcp.notification.web.PageQuery;
import java.util.List;
import org.junit.jupiter.api.Test;

class PageResponseTest {

    @Test
    void computesPageMetadata() {
        PageResponse<String> page = PageResponse.of(List.of("a", "b"), 0, 20, 134);

        assertThat(page.totalPages()).isEqualTo(7);
        assertThat(page.first()).isTrue();
        assertThat(page.last()).isFalse();
    }

    @Test
    void emptyResultIsFirstAndLast() {
        PageResponse<String> page = PageResponse.of(List.of(), 0, 20, 0);

        assertThat(page.totalPages()).isZero();
        assertThat(page.first()).isTrue();
        assertThat(page.last()).isTrue();
    }

    @Test
    void pageQueryRejectsOversizedPages() {
        assertThatThrownBy(() -> PageQuery.of(0, 101)).isInstanceOf(ValidationException.class);
        assertThat(PageQuery.of(null, null)).isEqualTo(new PageQuery(0, 20));
        assertThat(PageQuery.of(2, 10).offset()).isEqualTo(20);
    }
}

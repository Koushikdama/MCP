package com.shopmcp.inventory.dto.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shopmcp.inventory.exception.ValidationException;
import com.shopmcp.inventory.web.PageQuery;
import com.shopmcp.inventory.web.SortQuery;
import java.util.List;
import java.util.Set;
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

    @Test
    void sortQueryAllowsOnlyListedFields() {
        SortQuery fallback = new SortQuery("createdAt", true);

        assertThat(SortQuery.parse(null, Set.of("createdAt"), fallback)).isEqualTo(fallback);
        assertThat(SortQuery.parse("price,asc", Set.of("price"), fallback)).isEqualTo(new SortQuery("price", false));
        assertThatThrownBy(() -> SortQuery.parse("password,desc", Set.of("price"), fallback))
                .isInstanceOf(ValidationException.class);
    }
}

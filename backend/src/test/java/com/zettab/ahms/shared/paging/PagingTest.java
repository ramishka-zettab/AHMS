package com.zettab.ahms.shared.paging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class PagingTest {

    @Test
    void usesDefaultsWhenNothingIsGiven() {
        PageQuery q = PageQuery.of(null, null);
        assertThat(q.page()).isZero();
        assertThat(q.size()).isEqualTo(PageQuery.DEFAULT_SIZE);
    }

    @Test
    void keepsValidValues() {
        PageQuery q = PageQuery.of(2, 50);
        assertThat(q.page()).isEqualTo(2);
        assertThat(q.size()).isEqualTo(50);
    }

    @Test
    void capsTheSizeAtTheMaximum() {
        assertThat(PageQuery.of(0, PageQuery.MAX_SIZE + 1).size()).isEqualTo(PageQuery.MAX_SIZE);
    }

    @Test
    void rejectsNegativePageAndNonPositiveSize() {
        assertThatThrownBy(() -> PageQuery.of(-1, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PageQuery.of(0, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void worksOutTheNumberOfPages() {
        PageResult<String> r = PageResult.of(List.of("a"), PageQuery.of(0, 20), 41);
        assertThat(r.totalPages()).isEqualTo(3);
        assertThat(r.totalItems()).isEqualTo(41);
        assertThat(r.items()).containsExactly("a");
        assertThat(r.page()).isZero();
        assertThat(r.size()).isEqualTo(20);
    }

    @Test
    void anEmptyResultHasZeroPages() {
        assertThat(PageResult.of(List.of(), PageQuery.of(0, 20), 0).totalPages()).isZero();
    }
}

package com.ktayl.core.policy.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ContractNumberTest {
    @ParameterizedTest
    @CsvSource({"COMM_PROP,CP", "MARINE,MA", "ENGINEERING,EN", "FIN_LINES,FL", "AVIATION,OT"})
    void formatsByOriginalLineAndEffectiveYear(String product, String line) {
        String number = ContractNumber.issue(product, LocalDate.of(2007, 1, 1), prefix -> 48291);
        assertThat(number).isEqualTo(line + "-07-0048291");
        assertThat(ContractNumber.normalize(number)).isEqualTo(number);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "UW-ABCDEF012345", "MA-26-0000000", "CP-26-12345678", "C-P261234567"})
    void rejectsMalformedLookups(String input) {
        assertThatThrownBy(() -> ContractNumber.normalize(input)).isInstanceOf(IllegalArgumentException.class);
    }
}

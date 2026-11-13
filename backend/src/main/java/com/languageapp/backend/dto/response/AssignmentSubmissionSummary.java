package com.languageapp.backend.dto.response;

import java.math.BigDecimal;

public record AssignmentSubmissionSummary(long total, BigDecimal average, long published,
                                          long saved, long automatic, HardestQuestion hardest) {
    public record HardestQuestion(String question, long count) { }
}

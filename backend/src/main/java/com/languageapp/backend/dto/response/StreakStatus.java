package com.languageapp.backend.dto.response;

import java.time.Instant;
import java.time.LocalDate;

/** The current run and server clock used by the signed-in learner's streak display. */
public record StreakStatus(int days, LocalDate lastActivityDay, Instant serverNow, Instant nextDayAt) {}

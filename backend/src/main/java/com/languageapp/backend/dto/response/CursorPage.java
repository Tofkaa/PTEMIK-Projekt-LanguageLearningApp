package com.languageapp.backend.dto.response;

import java.util.List;

public record CursorPage<T>(List<T> items, String nextCursor, boolean hasMore) { }

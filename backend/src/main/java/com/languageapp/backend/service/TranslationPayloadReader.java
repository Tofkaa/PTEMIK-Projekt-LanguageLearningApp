package com.languageapp.backend.service;

import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The provider's smaller nesting budget is local to its parser, never a global mapper mutation.
 */
@Component
public class TranslationPayloadReader {
    private final ObjectMapper mapper;
    private final JsonFactory factory = JsonFactory.builder().streamReadConstraints(
            StreamReadConstraints.builder().maxNestingDepth(32).build()).build();

    public TranslationPayloadReader(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    JsonNode read(byte[] body) {
        try (var parser = factory.createParser(body)) {
            return mapper.readTree(parser);
        }
    }

    byte[] write(java.util.Map<String, String> payload) {
        return mapper.writeValueAsBytes(payload);
    }
}

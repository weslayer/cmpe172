package com.cmpe172.rental.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

// Retrieval for grounded answers: the policy file, one document per "## " section, in an in-memory vector store.
@Component
public class PolicyKnowledge {

    private static final int TOP_K = 3;

    private final EmbeddingModel embeddings;
    private final Resource source;
    private SimpleVectorStore store; // null until a load completes

    public PolicyKnowledge(EmbeddingModel embeddings,
            @Value("classpath:knowledge/rental-policies.md") Resource source) {
        this.embeddings = embeddings;
        this.source = source;
    }

    public List<String> search(String query) {
        return store().similaritySearch(SearchRequest.builder().query(query).topK(TOP_K).build())
                .stream()
                .map(Document::getText)
                .toList();
    }

    // Embeds on first use, so startup and tests never call the embedding API. Only a complete load is kept,
    // so a failed one is simply tried again next time.
    private synchronized SimpleVectorStore store() {
        if (store == null) {
            SimpleVectorStore loaded = SimpleVectorStore.builder(embeddings).build();
            loaded.add(sections());
            store = loaded;
        }
        return store;
    }

    private List<Document> sections() {
        try {
            return Arrays.stream(source.getContentAsString(StandardCharsets.UTF_8).split("\\R(?=## )"))
                    .filter(section -> section.startsWith("## "))
                    .map(section -> new Document(section.strip()))
                    .toList();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}

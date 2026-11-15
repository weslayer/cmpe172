package com.cmpe172.rental.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.core.io.ClassPathResource;

class PolicyKnowledgeTest {

    private final FakeEmbeddings embeddings = new FakeEmbeddings();
    private final PolicyKnowledge knowledge =
            new PolicyKnowledge(embeddings, new ClassPathResource("knowledge/rental-policies.md"));

    @Test
    void returnsTheMatchingPolicySectionFirst() {
        List<String> hits = knowledge.search("How much is the late fee?");

        assertThat(hits).hasSize(3);
        assertThat(hits.get(0)).startsWith("## Returns and late fees");
    }

    @Test
    void embedsThePolicyFileOnlyOnce() {
        knowledge.search("late fee");
        knowledge.search("cancel");

        assertThat(embeddings.sectionsEmbedded).isEqualTo(10); // the ten "## " sections, once
    }

    @Test
    void loadsAgainAfterAFailedLoad() {
        embeddings.failNext = true;

        assertThatThrownBy(() -> knowledge.search("late fee")).hasMessageContaining("embedding API down");
        assertThat(knowledge.search("late fee").get(0)).startsWith("## Returns and late fees");
    }

    // Embeds by keyword, so similarity is predictable without calling Gemini.
    private static final class FakeEmbeddings implements EmbeddingModel {

        int sectionsEmbedded;
        boolean failNext;

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            List<Embedding> results = new ArrayList<>();
            for (int i = 0; i < request.getInstructions().size(); i++) {
                results.add(new Embedding(embed(request.getInstructions().get(i)), i));
            }
            return new EmbeddingResponse(results);
        }

        // SimpleVectorStore embeds each document here, and each query through call().
        @Override
        public float[] embed(Document document) {
            if (failNext) {
                failNext = false;
                throw new IllegalStateException("embedding API down");
            }
            sectionsEmbedded++;
            return embed(document.getText());
        }

        @Override
        public float[] embed(String text) {
            String t = text.toLowerCase();
            return new float[] {t.contains("late fee") ? 1 : 0, t.contains("cancel") ? 1 : 0,
                    t.contains("generator") ? 1 : 0, 0.1f};
        }
    }
}

package com.channelallocation.ingestion;

import com.channelallocation.ai.MessageReviewController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
@SpringBootTest(properties = {"spring.ai.model.chat=anthropic", "spring.datasource.url=jdbc:h2:mem:live;MODE=PostgreSQL"})
class LiveMessageReviewTest {
    @Autowired MessageReviewController reviews;

    @Autowired org.springframework.jdbc.core.JdbcTemplate db;

    @Test void explainsASyntheticMessageWithAVerifiableCitation() {
        db.update("""
            UPDATE source_record SET payload = ? WHERE source_file = 'ops_comms_240.jsonl' AND row_number = 1
            """, """
            {"msg_id":"TEST-001","body":"For this fictional example, the blue route allows three toy boxes on Monday."}
            """);
        var review = reviews.review(1);
        assertThat(review.messageId()).isEqualTo("TEST-001");
        assertThat(review.summary()).isNotBlank();
        assertThat(review.quote()).isNotBlank();
    }
}

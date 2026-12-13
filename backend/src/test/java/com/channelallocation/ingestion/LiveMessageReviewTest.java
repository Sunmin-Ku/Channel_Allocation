package com.channelallocation.ingestion;

import com.channelallocation.ai.MessageReviewController;
import com.channelallocation.ai.PlannerChatController;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
@SpringBootTest(properties = {"spring.ai.model.chat=anthropic", "spring.datasource.url=jdbc:h2:mem:live;MODE=PostgreSQL"})
class LiveMessageReviewTest {
    @Autowired MessageReviewController reviews;

    @Autowired PlannerChatController chat;
    @Autowired DataService data;

    @Test void revisesTransferWeekAndExplainsCostUsingTheSameScenario() {
        var snapshot = data.snapshot().id();
        String question = "Can I ship 651 units of AP-RF01 from West to Northeast in W34 using standard freight?";
        var first = chat.chat(new PlannerChatController.Request(snapshot, question, "", List.of(), List.of()));
        assertThat(first.canAdd()).isFalse();
        assertThat(first.answer()).contains("MSG-168", "650");

        var turn = new PlannerChatController.Turn(question, first.scenario());
        String followUp = "What if I wait until W35?";
        var next = chat.chat(new PlannerChatController.Request(snapshot, followUp, "", List.of(turn), List.of()));
        assertThat(next.canAdd()).isTrue();
        assertThat(next.answer()).contains("MSG-231", "Arrival is W36", "short 180 units");
        var finalTurn = new PlannerChatController.Turn(followUp, next.scenario());
        var savings = chat.chat(new PlannerChatController.Request(snapshot, "What would that save over eight weeks?",
                "", List.of(turn, finalTurn), List.of()));
        assertThat(savings.scenario()).isEqualTo(next.scenario());
        assertThat(savings.answer()).contains("$142,350.00 in net savings", "versus $7,608,017.00");
    }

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

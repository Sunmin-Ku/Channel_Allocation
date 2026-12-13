package com.channelallocation.ingestion;

import com.channelallocation.ai.OperationalExtractor;
import com.channelallocation.ai.OperationalExtractor.Extraction;
import com.channelallocation.domain.Model.*;
import com.channelallocation.planning.PlanningService;
import com.channelallocation.rules.*;
import com.channelallocation.simulation.PlanValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.file.*;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {"spring.ai.model.chat=none", "workbench.starter-initial-delay=PT24H",
        "spring.datasource.url=jdbc:h2:mem:changedstarter;MODE=PostgreSQL"})
class ChangedStarterTest {
    private static final String NOTICE = "Warehouse phone directory refreshed.";
    private static final String CAP = "Replacing MSG-014, West to Northeast Standard_LTL in W34 allows 620 units total.";
    @TempDir static Path directory;
    @DynamicPropertySource
    static void changedFiles(DynamicPropertyRegistry properties) throws Exception {
        Path source = Path.of("../data/starter");
        try (var files = Files.list(source)) {
            for (Path path : files.toList()) Files.copy(path, directory.resolve(path.getFileName()));
        }
        var json = new ObjectMapper();
        Path file = directory.resolve("ops_comms_240.jsonl");
        var lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++) {
            var message = (tools.jackson.databind.node.ObjectNode) json.readTree(lines.get(i));
            String id = message.get("msg_id").asString();
            if (id.equals("MSG-001") || id.equals("MSG-002")) message.put("body", NOTICE);
            if (id.equals("MSG-168")) message.put("body", CAP);
            lines.set(i, json.writeValueAsString(message));
        }
        Files.write(file, lines);
        properties.add("workbench.data-dir", directory::toString);
    }

    @MockitoBean OperationalExtractor extractor;
    @Autowired RuleRepository rules;
    @Autowired PlanningService planning;
    @Autowired DataService data;
    @Autowired JdbcTemplate db;

    @Test void recoversChangedBodiesAndPublishesAllCurrentSourcesTogether() {
        when(extractor.extract(NOTICE)).thenReturn(new Extraction(List.of()));
        var rule = new Directive(Directive.Kind.LANE_CAP, "West", "Northeast", "Standard_LTL", "*",
                "*", "*", "*", "*", 34, 34, BigDecimal.valueOf(620), "MSG-014", CAP);
        when(extractor.extract(CAP)).thenThrow(new IllegalStateException("provider offline"))
                .thenReturn(new Extraction(List.of(rule)));
        rules.recoverStarter();
        assertThat(planning.portfolio().ruleStatus()).isEqualTo("PENDING_EXTRACTION");
        assertThat(db.queryForObject("SELECT count(*) FROM operational_message", Integer.class)).isZero();

        rules.recoverStarter();
        rules.recoverStarter();
        verify(extractor).extract(NOTICE);
        verify(extractor, times(2)).extract(CAP);
        verifyNoMoreInteractions(extractor);
        assertThat(rules.current().version).isOne();
        assertThat(planning.portfolio().ruleStatus()).isEqualTo("VERIFIED");
        assertThat(db.queryForObject("SELECT count(*) FROM operational_message", Integer.class)).isEqualTo(240);
        var move = new Action(ActionType.TRANSFER, "AP-RF01", "West", "Northeast", "Standard_LTL", 34, 621, null);
        assertThatThrownBy(() -> planning.simulate(data.snapshot().id(), 1, List.of(move)))
                .isInstanceOfSatisfying(PlanValidationException.class,
                        e -> assertThat(e.violations().getFirst().message()).contains("MSG-168", "620"));
    }
}

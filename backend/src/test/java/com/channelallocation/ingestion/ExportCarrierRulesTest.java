package com.channelallocation.ingestion;

import com.channelallocation.ai.CarrierRuleExtractor;
import com.channelallocation.simulation.CarrierPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;

@SpringBootTest(properties={"spring.ai.model.chat=anthropic","spring.datasource.url=jdbc:h2:mem:export"})
@EnabledIfEnvironmentVariable(named="CARRIER_EXPORT_PATH", matches=".+")
class ExportCarrierRulesTest {
    @Autowired DataService data;
    @Autowired ChatModel model;
    @Autowired ObjectMapper json;

    @Test void extractReleaseBundle() throws Exception {
        var snapshot = data.snapshot();
        var messages = snapshot.messages();
        var rules = new ArrayList<CarrierPolicy.Rule>();
        for (int start=0; start<messages.size(); start+=40) {
            rules.addAll(CarrierRuleExtractor.extract(model, json, messages.subList(start, Math.min(start+40,messages.size()))));
        }
        var bundle = new CarrierPolicy.Bundle(snapshot.hashes().get("ops_comms_240.jsonl"),CarrierRuleExtractor.MODEL,CarrierRuleExtractor.VERSION,rules);
        new CarrierPolicy(snapshot,bundle);
        Files.writeString(Path.of(System.getenv("CARRIER_EXPORT_PATH")),json.writerWithDefaultPrettyPrinter().writeValueAsString(bundle));
    }
}

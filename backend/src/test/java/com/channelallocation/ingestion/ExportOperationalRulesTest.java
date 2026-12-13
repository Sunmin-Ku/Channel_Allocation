package com.channelallocation.ingestion;

import com.channelallocation.ai.OperationalExtractor;
import com.channelallocation.ai.OperationalExtractor.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

@SpringBootTest(properties={"spring.ai.model.chat=anthropic","spring.datasource.url=jdbc:h2:mem:opsexport;MODE=PostgreSQL"})
@EnabledIfEnvironmentVariable(named="OPS_EXPORT_DIR",matches=".+")
class ExportOperationalRulesTest {
    @Autowired OperationalExtractor extractor;
    @Autowired DataService data;
    @Autowired ObjectMapper json;
    @Test void exportValidatedUniqueBodies() throws Exception {
        Path dir=Path.of(System.getenv("OPS_EXPORT_DIR"));
        Files.createDirectories(dir);
        var bodies=new TreeMap<String,String>();
        data.snapshot().messages().forEach(m -> bodies.put(OperationalExtractor.hash(m.get("body")),m.get("body")));
        var results=new ConcurrentSkipListMap<String,Extraction>();
        try (var pool=Executors.newFixedThreadPool(3)) {
            var tasks=new ArrayList<Future<?>>();
            bodies.forEach((hash,body) -> tasks.add(pool.submit(() -> {
                Path file=dir.resolve(hash+".json");
                var out=Files.exists(file) ? json.readValue(Files.readString(file),Extraction.class) : extractor.extract(body);
                Files.writeString(file,json.writeValueAsString(out));
                results.put(hash,out);
                return null;
            })));
            for(var task:tasks) task.get();
        }
        var bundle=new Bundle(data.snapshot().hashes().get("ops_comms_240.jsonl"),OperationalExtractor.MODEL,OperationalExtractor.VERSION,results);
        Files.writeString(dir.resolve("operations.json"),json.writerWithDefaultPrettyPrinter().writeValueAsString(bundle));
    }
}

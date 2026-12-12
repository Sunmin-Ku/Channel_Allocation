package com.channelallocation.ingestion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.channelallocation.simulation.SimulationEngine;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class StarterDataLoaderTest {
    @Test void suppliedSnapshotReconcilesAndBaselineConservesEveryBalance() throws Exception {
        var loader=new StarterDataLoader(new ObjectMapper());var snapshot=loader.load(Path.of("../data/starter"));
        assertThat(snapshot.skus()).hasSize(120);assertThat(snapshot.dcs()).hasSize(5);assertThat(snapshot.weeks()).hasSize(4800);
        assertThat(snapshot.history()).hasSize(62400);assertThat(snapshot.messages()).hasSize(240);
        assertThat(snapshot.id()).isEqualTo(loader.load(Path.of("../data/starter")).id());
        var result=new SimulationEngine().simulate(snapshot,List.of());
        assertThat(result.totalCost()).isPositive();assertThat(result.balances()).hasSize(4800);
        result.balances().forEach(r->{assertThat(r.opening()+r.factoryReceipts()-r.fulfilled()).isEqualTo(r.ending());assertThat(r.ending()).isNotNegative();});
        System.out.println("VERIFIED SNAPSHOT "+snapshot.id()+" source counts="+snapshot.counts()+" baseline="+result.totalCost()+" fill="+result.fillRate());
    }
}

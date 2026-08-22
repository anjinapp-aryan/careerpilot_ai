package ai.careerpilot.jobdiscovery;

import ai.careerpilot.domain.Job;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SourceQualityBoosterTest {

    private final SourceQualityBooster booster = new SourceQualityBooster(new SourceQualityClassifier(), true);

    private Job job(String source) {
        return Job.builder().title("Senior Java Engineer").source(source).build();
    }

    @Test
    void directAtsGetsTheMaxBoost() {
        assertEquals(SourceQualityBooster.MAX_BOOST, booster.computeBoost(job("greenhouse")));
    }

    @Test
    void trustedAggregatorGetsASmallerBoost() {
        int boost = booster.computeBoost(job("adzuna"));
        assertTrue(boost > 0 && boost < SourceQualityBooster.MAX_BOOST);
    }

    @Test
    void remoteBoardAndUnknownGetZero() {
        assertEquals(0, booster.computeBoost(job("remoteok")));
        assertEquals(0, booster.computeBoost(job("some-unknown-source")));
    }

    @Test
    void boostNeverExceedsTheConfiguredCap() {
        for (String source : new String[]{"greenhouse", "lever", "ashby", "smartrecruiters", "workday", "adzuna", "jooble", "remoteok", "arbeitnow", "ai-dev-jobs", "unknown"}) {
            int boost = booster.computeBoost(job(source));
            assertTrue(boost <= SourceQualityBooster.MAX_BOOST, source + " exceeded cap: " + boost);
            assertTrue(boost >= 0, source + " went negative: " + boost + " — no penalty is ever produced");
        }
    }

    @Test
    void nullJobIsZeroNeverThrows() {
        assertEquals(0, booster.computeBoost(null));
    }

    @Test
    void inactiveWhenFlagIsOff() {
        SourceQualityBooster off = new SourceQualityBooster(new SourceQualityClassifier(), false);
        assertFalse(off.isActive());
    }

    @Test
    void strongSkillRoleMatchStillDominatesAWeakSourceQualityDifference() {
        // Two jobs: A is a direct-ATS posting with a mediocre base score; B is an unknown-source
        // posting with a much stronger base score. The +3 cap can never close a large base gap.
        int baseA = 60; // direct ATS, weaker role fit
        int baseB = 90; // unknown source, strong role fit
        int boostedA = Math.min(100, baseA + booster.computeBoost(job("greenhouse")));
        int boostedB = Math.min(100, baseB + booster.computeBoost(job("some-unknown-source")));
        assertTrue(boostedB > boostedA, "a 30-point base gap must not be overcome by a max +3 source-quality boost");
    }
}

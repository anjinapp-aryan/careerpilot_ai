package ai.careerpilot.jobdiscovery;

import ai.careerpilot.domain.Job;
import ai.careerpilot.jobdiscovery.provider.RawJob;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Converts a provider's {@link RawJob} into a persistable {@link Job} for the global
 * discovered pool ({@code org_id = NULL}). Responsibilities: strip HTML from descriptions,
 * infer country/city from a free-text location when the provider didn't supply them, and
 * extract skills from title+description when absent. Pure functions, no I/O.
 */
@Component
public class JobNormalizer {

    private static final int MAX_DESCRIPTION = 8000;

    /** Major-city → country, so "Bangalore" / "Berlin" resolve even without a country token. */
    private static final Map<String, String> CITY_COUNTRY = buildCityCountry();
    /** Country names/codes we recognise directly inside a location string. */
    private static final Map<String, String> COUNTRY_ALIASES = buildCountryAliases();

    private final JobScoring scoring;
    private final JobEnricher enricher;
    private final boolean enrichEnabled;
    private final StructuredSkillExtractor structuredSkillExtractor;
    private final JobIntelligenceClassifier intelligenceClassifier;
    private final SourceQualityClassifier sourceQualityClassifier;
    private final ObjectMapper mapper = new ObjectMapper();

    public JobNormalizer(JobScoring scoring,
                         JobEnricher enricher,
                         @Value("${jobs.enrich.enabled:true}") boolean enrichEnabled,
                         StructuredSkillExtractor structuredSkillExtractor,
                         JobIntelligenceClassifier intelligenceClassifier,
                         SourceQualityClassifier sourceQualityClassifier) {
        this.scoring = scoring;
        this.enricher = enricher;
        this.enrichEnabled = enrichEnabled;
        this.structuredSkillExtractor = structuredSkillExtractor;
        this.intelligenceClassifier = intelligenceClassifier;
        this.sourceQualityClassifier = sourceQualityClassifier;
    }

    public Job toJob(RawJob raw, String source) {
        String description = truncate(stripHtml(raw.description()), MAX_DESCRIPTION);
        String location = blankToNull(raw.location());

        String country = firstNonBlank(raw.country(), inferCountry(location));
        String city = firstNonBlank(raw.city(), inferCity(location));

        String skillText = (raw.title() == null ? "" : raw.title()) + " " + description;
        List<String> skills = (raw.skills() != null && !raw.skills().isEmpty())
                ? raw.skills()
                : scoring.extractSkills(skillText);

        boolean remote = Boolean.TRUE.equals(raw.remote())
                || (location != null && location.toLowerCase().contains("remote"));

        // Phase 3/4 — one extraction pass over the full text, reused for both the persisted
        // structured-skill list and the Phase 4 intelligence classification (never recomputed).
        List<StructuredSkill> structured = structuredSkillExtractor.extract(skillText);
        List<StructuredSkill> titleStructured = structuredSkillExtractor.extract(raw.title());
        JobIntelligence intelligence = intelligenceClassifier.classify(structured, titleStructured);
        java.time.Instant now = java.time.Instant.now();

        Job job = Job.builder()
                .orgId(null) // global discovered pool
                .title(safe(raw.title(), "Untitled role"))
                .company(safe(raw.company(), "Unknown"))
                .location(location)
                .description(safe(description, "No description provided."))
                .source(source)
                .externalId(raw.externalId())
                .externalUrl(raw.sourceUrl())
                .sourceUrl(raw.sourceUrl())
                .country(country)
                .city(city)
                .remote(remote)
                .salaryMin(raw.salaryMin())
                .salaryMax(raw.salaryMax())
                .currency(raw.currency())
                .salaryRange(formatSalary(raw.salaryMin(), raw.salaryMax(), raw.currency()))
                .skills(skills.isEmpty() ? null : String.join(",", skills))
                .structuredSkillsJson(toJsonOrNull(structured))
                .techDomainsJson(toJsonOrNull(intelligence.techDomains()))
                .aiRelevance(intelligence.aiRelevance().name())
                .agenticAiRelevance(intelligence.agenticAiRelevance().name())
                .firstSeenAt(now)
                .lastSeenAt(now)
                .sourceQuality(sourceQualityClassifier.classify(source).name())
                .postedDate(raw.postedDate())
                .postedAt(raw.postedDate())
                .build();
        if (enrichEnabled) enricher.enrich(job);
        return job;
    }

    /**
     * JSON-encode any non-empty collection for a {@code jsonb} column; {@code null} (never an
     * empty {@code "[]"}/{@code "{}"}) when there's nothing to store, so the column stays
     * genuinely empty rather than holding a meaningless placeholder.
     */
    private String toJsonOrNull(Collection<?> value) {
        if (value == null || value.isEmpty()) return null;
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            return null;
        }
    }

    /** Copy mutable discovery fields from a freshly-normalized job onto an existing row (upsert). */
    public void merge(Job target, Job fresh) {
        target.setTitle(fresh.getTitle());
        target.setCompany(fresh.getCompany());
        target.setLocation(fresh.getLocation());
        target.setDescription(fresh.getDescription());
        target.setCountry(fresh.getCountry());
        target.setCity(fresh.getCity());
        target.setRemote(fresh.getRemote());
        target.setSalaryMin(fresh.getSalaryMin());
        target.setSalaryMax(fresh.getSalaryMax());
        target.setCurrency(fresh.getCurrency());
        target.setSalaryRange(fresh.getSalaryRange());
        target.setSkills(fresh.getSkills());
        target.setStructuredSkillsJson(fresh.getStructuredSkillsJson());
        target.setTechDomainsJson(fresh.getTechDomainsJson());
        target.setAiRelevance(fresh.getAiRelevance());
        target.setAgenticAiRelevance(fresh.getAgenticAiRelevance());
        target.setSourceQuality(fresh.getSourceQuality());
        // Phase 4: lastSeenAt is refreshed on every re-confirmation; firstSeenAt is deliberately
        // NEVER touched here — it must stay whatever it was set to on the job's original insert.
        target.setLastSeenAt(fresh.getLastSeenAt());
        target.setSourceUrl(fresh.getSourceUrl());
        target.setExternalUrl(fresh.getExternalUrl());
        target.setPostedDate(fresh.getPostedDate());
        target.setPostedAt(fresh.getPostedAt());
        // Carry over enrichment derived on the fresh copy (idempotent, keyword-based).
        target.setRemoteType(fresh.getRemoteType());
        target.setSponsorshipAvailable(fresh.getSponsorshipAvailable());
        target.setSponsorshipStatus(fresh.getSponsorshipStatus());
        target.setRelocationSupport(fresh.getRelocationSupport());
        target.setCompanySize(fresh.getCompanySize());
        target.setRequiredExperience(fresh.getRequiredExperience());
        target.setJobFamily(fresh.getJobFamily());
    }

    // ── inference helpers ──────────────────────────────────────────────────────────

    String inferCountry(String location) {
        if (location == null) return null;
        String loc = location.toLowerCase();
        for (Map.Entry<String, String> e : COUNTRY_ALIASES.entrySet()) {
            if (containsToken(loc, e.getKey())) return e.getValue();
        }
        for (Map.Entry<String, String> e : CITY_COUNTRY.entrySet()) {
            if (containsToken(loc, e.getKey())) return e.getValue();
        }
        return null;
    }

    String inferCity(String location) {
        if (location == null) return null;
        String loc = location.toLowerCase();
        for (String city : CITY_COUNTRY.keySet()) {
            if (containsToken(loc, city)) return capitalize(city);
        }
        // Fall back to the part before the first comma if it isn't a country token.
        String[] parts = location.split(",");
        if (parts.length > 0) {
            String head = parts[0].trim();
            if (!head.isEmpty() && inferCountryDirect(head.toLowerCase()) == null
                    && !head.equalsIgnoreCase("remote")) {
                return head;
            }
        }
        return null;
    }

    private String inferCountryDirect(String token) {
        return COUNTRY_ALIASES.entrySet().stream()
                .filter(e -> containsToken(token, e.getKey()))
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }

    private static boolean containsToken(String haystack, String token) {
        // word-ish boundary so "us" doesn't match "industry"
        return haystack.matches(".*(^|[^a-z])" + java.util.regex.Pattern.quote(token) + "([^a-z]|$).*");
    }

    // ── formatting helpers ──────────────────────────────────────────────────────────

    static String stripHtml(String html) {
        if (html == null) return null;
        return html.replaceAll("<[^>]+>", " ")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'")
                .replaceAll("[ \\t]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    private static String formatSalary(java.math.BigDecimal min, java.math.BigDecimal max, String currency) {
        if (min == null && max == null) return null;
        String cur = currency == null ? "" : currency + " ";
        if (min != null && max != null) return cur + compact(min) + " – " + compact(max);
        return cur + compact(min != null ? min : max);
    }

    private static String compact(java.math.BigDecimal v) {
        long n = v.longValue();
        if (n >= 1000) return (n / 1000) + "k";
        return String.valueOf(n);
    }

    private static String safe(String v, String fallback) {
        return (v == null || v.isBlank()) ? fallback : v.trim();
    }

    private static String blankToNull(String v) {
        return (v == null || v.isBlank()) ? null : v.trim();
    }

    private static String firstNonBlank(String a, String b) {
        return (a != null && !a.isBlank()) ? a : b;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return Arrays.stream(s.split(" "))
                .map(w -> w.isEmpty() ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1))
                .reduce((a, b) -> a + " " + b).orElse(s);
    }

    private static Map<String, String> buildCountryAliases() {
        // Insertion order matters: multi-word / specific aliases are checked before short codes
        // (LinkedHashMap iteration order) so "united states" wins before a bare "us" could fire.
        Map<String, String> m = new LinkedHashMap<>();
        m.put("india", "India");
        m.put("bharat", "India");
        m.put("united states", "United States");
        m.put("united states of america", "United States");
        m.put("u.s.a.", "United States");
        m.put("u.s.", "United States");
        m.put("usa", "United States");
        m.put("united kingdom", "United Kingdom");
        m.put("great britain", "United Kingdom");
        m.put("england", "United Kingdom");
        m.put("scotland", "United Kingdom");
        m.put("wales", "United Kingdom");
        m.put("u.k.", "United Kingdom");
        m.put("uk", "United Kingdom");
        m.put("canada", "Canada");
        m.put("germany", "Germany");
        m.put("deutschland", "Germany");
        m.put("netherlands", "Netherlands");
        m.put("the netherlands", "Netherlands");
        m.put("holland", "Netherlands");
        m.put("singapore", "Singapore");
        m.put("australia", "Australia");
        m.put("united arab emirates", "United Arab Emirates");
        m.put("uae", "United Arab Emirates");
        m.put("ireland", "Ireland");
        m.put("france", "France");
        m.put("spain", "Spain");
        m.put("españa", "Spain");
        m.put("italy", "Italy");
        m.put("italia", "Italy");
        m.put("poland", "Poland");
        m.put("polska", "Poland");
        m.put("portugal", "Portugal");
        m.put("switzerland", "Switzerland");
        m.put("austria", "Austria");
        m.put("österreich", "Austria");
        m.put("belgium", "Belgium");
        m.put("sweden", "Sweden");
        m.put("norway", "Norway");
        m.put("denmark", "Denmark");
        m.put("finland", "Finland");
        m.put("brazil", "Brazil");
        m.put("brasil", "Brazil");
        m.put("mexico", "Mexico");
        m.put("japan", "Japan");
        m.put("china", "China");
        m.put("new zealand", "New Zealand");
        m.put("south africa", "South Africa");
        m.put("israel", "Israel");
        m.put("pakistan", "Pakistan");
        m.put("bangladesh", "Bangladesh");
        m.put("philippines", "Philippines");
        m.put("malaysia", "Malaysia");
        m.put("indonesia", "Indonesia");
        m.put("nigeria", "Nigeria");
        m.put("kenya", "Kenya");
        m.put("egypt", "Egypt");
        m.put("turkey", "Turkey");
        m.put("türkiye", "Turkey");
        m.put("romania", "Romania");
        m.put("ukraine", "Ukraine");
        m.put("czech republic", "Czech Republic");
        m.put("czechia", "Czech Republic");
        m.put("greece", "Greece");
        return m;
    }

    private static Map<String, String> buildCityCountry() {
        Map<String, String> m = new LinkedHashMap<>();
        // India
        for (String c : List.of("bangalore", "bengaluru", "hyderabad", "pune", "chennai",
                "mumbai", "delhi", "new delhi", "gurgaon", "gurugram", "noida", "kolkata",
                "ahmedabad", "kochi", "trivandrum", "coimbatore", "jaipur", "indore", "nagpur"))
            m.put(c, "India");
        // United States
        for (String c : List.of("san francisco", "new york", "nyc", "seattle", "austin", "boston",
                "chicago", "los angeles", "denver", "atlanta", "dallas", "houston", "san jose",
                "san diego", "washington", "miami", "philadelphia", "phoenix", "portland",
                "san antonio", "palo alto", "mountain view", "sunnyvale", "redmond", "raleigh"))
            m.put(c, "United States");
        // United Kingdom
        for (String c : List.of("london", "manchester", "edinburgh", "cambridge", "birmingham",
                "leeds", "glasgow", "bristol", "oxford", "reading", "cardiff", "belfast"))
            m.put(c, "United Kingdom");
        // Germany
        for (String c : List.of("berlin", "munich", "münchen", "hamburg", "frankfurt", "cologne",
                "köln", "stuttgart", "düsseldorf", "dusseldorf", "leipzig", "dresden", "nuremberg"))
            m.put(c, "Germany");
        // Canada
        for (String c : List.of("toronto", "vancouver", "montreal", "montréal", "ottawa",
                "calgary", "edmonton", "waterloo", "quebec"))
            m.put(c, "Canada");
        // Australia
        for (String c : List.of("sydney", "melbourne", "brisbane", "perth", "canberra", "adelaide"))
            m.put(c, "Australia");
        // Netherlands
        for (String c : List.of("amsterdam", "rotterdam", "the hague", "utrecht", "eindhoven"))
            m.put(c, "Netherlands");
        // Rest of Europe
        m.put("paris", "France");
        m.put("lyon", "France");
        m.put("madrid", "Spain");
        m.put("barcelona", "Spain");
        m.put("lisbon", "Portugal");
        m.put("porto", "Portugal");
        m.put("milan", "Italy");
        m.put("rome", "Italy");
        m.put("dublin", "Ireland");
        m.put("zurich", "Switzerland");
        m.put("geneva", "Switzerland");
        m.put("vienna", "Austria");
        m.put("brussels", "Belgium");
        m.put("stockholm", "Sweden");
        m.put("oslo", "Norway");
        m.put("copenhagen", "Denmark");
        m.put("helsinki", "Finland");
        m.put("warsaw", "Poland");
        m.put("krakow", "Poland");
        m.put("kraków", "Poland");
        m.put("bucharest", "Romania");
        m.put("prague", "Czech Republic");
        m.put("athens", "Greece");
        // Asia / Middle East / others
        m.put("singapore", "Singapore");
        m.put("dubai", "United Arab Emirates");
        m.put("abu dhabi", "United Arab Emirates");
        m.put("tel aviv", "Israel");
        m.put("tokyo", "Japan");
        m.put("shanghai", "China");
        m.put("beijing", "China");
        m.put("manila", "Philippines");
        m.put("kuala lumpur", "Malaysia");
        m.put("jakarta", "Indonesia");
        m.put("são paulo", "Brazil");
        m.put("sao paulo", "Brazil");
        m.put("mexico city", "Mexico");
        m.put("auckland", "New Zealand");
        m.put("cape town", "South Africa");
        m.put("johannesburg", "South Africa");
        m.put("lagos", "Nigeria");
        m.put("nairobi", "Kenya");
        return m;
    }
}

package ai.careerpilot.jobdiscovery;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic (AI-free) AI/Agentic-AI technology classification — Phase 1 of the Career
 * Intelligence roadmap. Sits alongside {@link JobTaxonomy} rather than inside it: {@link
 * JobTaxonomy} classifies job <i>roles</i>/<i>titles</i> (BACKEND, ML, LEAD, …); this class
 * classifies <i>technologies mentioned in free text</i> into a small, practical {@link
 * TechnologyDomain} vocabulary. The two axes overlap in name only (both happen to have a
 * "DATA"/"SECURITY"-shaped concept) — they are never merged.
 *
 * <p>Matching is deterministic and boundary-safe throughout, reusing {@link
 * JobTaxonomy#containsToken}. No LLM call, no database, no persistence — Phase 1 is
 * classification-only; nothing here is written to a {@code Job} row yet (that's a future phase).
 *
 * <p>Three deliberate exclusions from the raw acronym list requested for this phase, each with a
 * concrete false-positive reason found while designing this class (kept out rather than shipped
 * broken):
 * <ul>
 *   <li><b>CV</b> — not included as a bare token. "CV" overwhelmingly means "curriculum vitae" in
 *       job postings ("submit your CV to…"), not "computer vision" — word-boundary matching does
 *       not fix this, since a real posting genuinely uses "CV" as a standalone word. Only the
 *       unambiguous phrase {@code "computer vision"} is matched.</li>
 *   <li><b>API</b> — not included at all. "API" is a generic software term ("REST API", "API
 *       design") present in the overwhelming majority of ordinary backend postings; treating it as
 *       an AI/Agentic-AI signal would misclassify most non-AI backend jobs.</li>
 *   <li><b>SDK</b> — not included as a bare token, for the same reason ("Android SDK", "iOS SDK"
 *       are ubiquitous in ordinary mobile postings). It appears only inside the specific phrase
 *       {@code "openai agents sdk"}.</li>
 * </ul>
 */
@Component
public class TechnologyTaxonomy {

    /** Practical 7-value vocabulary — SOFTWARE/CLOUD/DATA/SECURITY/OTHER_TECH are reserved for a
     *  future phase; this phase populates only AI_ML and AGENTIC_AI. */
    public enum TechnologyDomain {
        SOFTWARE, CLOUD, DATA, AI_ML, AGENTIC_AI, SECURITY, OTHER_TECH
    }

    private record Entry(String canonicalName, List<String> aliases, TechnologyDomain domain, String category) {}

    /** Phase 3 — one match against this canonical vocabulary, with its full metadata. */
    public record TechnologyMatch(String canonicalName, TechnologyDomain domain, String category) {}

    private static final List<Entry> VOCABULARY = buildVocabulary();

    /**
     * Phase 3 — every alias across the whole vocabulary, lower-cased, pointing at its owning
     * {@link Entry}. This is the single canonicalization source Phase 3's {@code
     * StructuredSkillExtractor} uses to recognize when a legacy {@code JobScoring.SKILL_VOCABULARY}
     * hit ("langgraph", "retrieval augmented generation", …) is really the same technology this
     * taxonomy already represents canonically — so it can be emitted once, not twice.
     */
    private static final Map<String, Entry> ALIAS_INDEX = buildAliasIndex();

    /** Distinct {@link TechnologyDomain}s detected anywhere in the given free text (title + description). */
    public Set<TechnologyDomain> classifyDomains(String text) {
        if (text == null || text.isBlank()) return Set.of();
        String haystack = text.toLowerCase();
        Set<TechnologyDomain> out = new LinkedHashSet<>();
        for (Entry e : VOCABULARY) {
            if (matchesAny(haystack, e.aliases())) out.add(e.domain());
        }
        return out;
    }

    /** Canonical technology names detected in the given free text, for future explainability use. */
    public List<String> matchedTechnologies(String text) {
        if (text == null || text.isBlank()) return List.of();
        String haystack = text.toLowerCase();
        return VOCABULARY.stream()
                .filter(e -> matchesAny(haystack, e.aliases()))
                .map(Entry::canonicalName)
                .distinct()
                .toList();
    }

    /** Phase 3 — same detection as {@link #matchedTechnologies}, with domain/category attached. */
    public List<TechnologyMatch> matchedTechnologyDetails(String text) {
        if (text == null || text.isBlank()) return List.of();
        String haystack = text.toLowerCase();
        return VOCABULARY.stream()
                .filter(e -> matchesAny(haystack, e.aliases()))
                .map(e -> new TechnologyMatch(e.canonicalName(), e.domain(), e.category()))
                .toList();
    }

    /**
     * Phase 3 — is {@code rawTerm} (typically a raw {@code JobScoring.SKILL_VOCABULARY} hit, e.g.
     * {@code "langgraph"} or {@code "retrieval augmented generation"}) exactly one of this
     * taxonomy's own known aliases? Used to drop the legacy, uncategorized duplicate when the
     * canonical taxonomy entry already represents the same technology — deliberately exact-string
     * matching only (no fuzzy/substring similarity), so two unrelated but similarly-spelled terms
     * are never merged.
     */
    public boolean isKnownAlias(String rawTerm) {
        if (rawTerm == null) return false;
        return ALIAS_INDEX.containsKey(rawTerm.toLowerCase().trim());
    }

    private static Map<String, Entry> buildAliasIndex() {
        Map<String, Entry> idx = new HashMap<>();
        for (Entry e : VOCABULARY) {
            for (String alias : e.aliases()) {
                idx.put(alias.toLowerCase().trim(), e);
            }
        }
        return idx;
    }

    private static boolean matchesAny(String haystack, List<String> aliases) {
        for (String alias : aliases) {
            if (JobTaxonomy.containsToken(haystack, alias)) return true;
        }
        return false;
    }

    private static List<Entry> buildVocabulary() {
        return List.of(
                // ── AI_ML : core-ml ─────────────────────────────────────────────
                new Entry("AI", List.of("ai", "artificial intelligence"), TechnologyDomain.AI_ML, "core-ml"),
                new Entry("ML", List.of("ml", "machine learning"), TechnologyDomain.AI_ML, "core-ml"),
                new Entry("Deep Learning", List.of("deep learning"), TechnologyDomain.AI_ML, "core-ml"),
                new Entry("NLP", List.of("nlp", "natural language processing"), TechnologyDomain.AI_ML, "core-ml"),
                new Entry("Computer Vision", List.of("computer vision"), TechnologyDomain.AI_ML, "core-ml"),
                new Entry("Embeddings", List.of("embeddings", "embedding"), TechnologyDomain.AI_ML, "core-ml"),
                new Entry("Fine-tuning", List.of("fine-tuning", "fine tuning", "finetuning"), TechnologyDomain.AI_ML, "core-ml"),
                new Entry("MLOps", List.of("mlops"), TechnologyDomain.AI_ML, "core-ml"),
                new Entry("LLMOps", List.of("llmops"), TechnologyDomain.AI_ML, "core-ml"),

                // ── AI_ML : genai ────────────────────────────────────────────────
                new Entry("LLM", List.of("llm", "large language model"), TechnologyDomain.AI_ML, "genai"),
                new Entry("Generative AI", List.of("generative ai", "genai", "gen ai"), TechnologyDomain.AI_ML, "genai"),

                // ── AI_ML : platform ─────────────────────────────────────────────
                new Entry("AWS Bedrock", List.of("aws bedrock"), TechnologyDomain.AI_ML, "platform"),
                new Entry("SageMaker", List.of("sagemaker", "amazon sagemaker"), TechnologyDomain.AI_ML, "platform"),
                new Entry("Azure OpenAI", List.of("azure openai"), TechnologyDomain.AI_ML, "platform"),
                new Entry("Azure AI", List.of("azure ai"), TechnologyDomain.AI_ML, "platform"),
                new Entry("Vertex AI", List.of("vertex ai", "google vertex ai"), TechnologyDomain.AI_ML, "platform"),
                new Entry("Gemini", List.of("gemini"), TechnologyDomain.AI_ML, "platform"),
                new Entry("OpenAI", List.of("openai", "open ai"), TechnologyDomain.AI_ML, "platform"),
                new Entry("Anthropic", List.of("anthropic"), TechnologyDomain.AI_ML, "platform"),
                new Entry("Claude", List.of("claude"), TechnologyDomain.AI_ML, "platform"),

                // ── AI_ML : infra ────────────────────────────────────────────────
                new Entry("vLLM", List.of("vllm"), TechnologyDomain.AI_ML, "infra"),
                new Entry("Ollama", List.of("ollama"), TechnologyDomain.AI_ML, "infra"),
                new Entry("Hugging Face", List.of("hugging face", "huggingface"), TechnologyDomain.AI_ML, "infra"),

                // ── AI_ML : gateway ──────────────────────────────────────────────
                new Entry("AI Gateway", List.of("ai gateway"), TechnologyDomain.AI_ML, "gateway"),
                new Entry("LLM Gateway", List.of("llm gateway"), TechnologyDomain.AI_ML, "gateway"),
                new Entry("Model Routing", List.of("model routing"), TechnologyDomain.AI_ML, "gateway"),
                new Entry("Prompt Engineering", List.of("prompt engineering"), TechnologyDomain.AI_ML, "gateway"),
                new Entry("AI Observability", List.of("ai observability"), TechnologyDomain.AI_ML, "gateway"),
                new Entry("AI Guardrails", List.of("ai guardrails"), TechnologyDomain.AI_ML, "gateway"),

                // ── AGENTIC_AI : agents ──────────────────────────────────────────
                new Entry("AI Agents", List.of("ai agents", "ai agent"), TechnologyDomain.AGENTIC_AI, "agents"),
                new Entry("Agentic AI", List.of("agentic ai", "agentic systems"), TechnologyDomain.AGENTIC_AI, "agents"),
                new Entry("Multi-Agent Systems", List.of("multi-agent", "multi agent", "multi-agent systems"), TechnologyDomain.AGENTIC_AI, "agents"),
                new Entry("Autonomous Agents", List.of("autonomous agents", "autonomous agent"), TechnologyDomain.AGENTIC_AI, "agents"),
                new Entry("Tool Calling", List.of("tool calling"), TechnologyDomain.AGENTIC_AI, "agents"),
                new Entry("Function Calling", List.of("function calling"), TechnologyDomain.AGENTIC_AI, "agents"),
                new Entry("Agent Orchestration", List.of("agent orchestration"), TechnologyDomain.AGENTIC_AI, "agents"),

                // ── AGENTIC_AI : frameworks ──────────────────────────────────────
                new Entry("LangGraph", List.of("langgraph"), TechnologyDomain.AGENTIC_AI, "frameworks"),
                new Entry("LangChain", List.of("langchain"), TechnologyDomain.AGENTIC_AI, "frameworks"),
                new Entry("LangFlow", List.of("langflow"), TechnologyDomain.AGENTIC_AI, "frameworks"),
                new Entry("LlamaIndex", List.of("llamaindex", "llama index"), TechnologyDomain.AGENTIC_AI, "frameworks"),
                new Entry("CrewAI", List.of("crewai", "crew ai"), TechnologyDomain.AGENTIC_AI, "frameworks"),
                new Entry("AutoGen", List.of("autogen"), TechnologyDomain.AGENTIC_AI, "frameworks"),
                new Entry("Semantic Kernel", List.of("semantic kernel"), TechnologyDomain.AGENTIC_AI, "frameworks"),
                new Entry("DSPy", List.of("dspy"), TechnologyDomain.AGENTIC_AI, "frameworks"),
                new Entry("OpenAI Agents SDK", List.of("openai agents sdk"), TechnologyDomain.AGENTIC_AI, "frameworks"),

                // ── AGENTIC_AI : infra ───────────────────────────────────────────
                new Entry("MCP", List.of("mcp", "model context protocol"), TechnologyDomain.AGENTIC_AI, "infra"),
                new Entry("RAG", List.of("rag", "retrieval augmented generation", "retrieval-augmented generation"), TechnologyDomain.AGENTIC_AI, "infra"),
                new Entry("Vector Database", List.of("vector database", "vector db", "vector search"), TechnologyDomain.AGENTIC_AI, "infra"),
                new Entry("pgvector", List.of("pgvector"), TechnologyDomain.AGENTIC_AI, "infra"),
                new Entry("Pinecone", List.of("pinecone"), TechnologyDomain.AGENTIC_AI, "infra"),
                new Entry("Weaviate", List.of("weaviate"), TechnologyDomain.AGENTIC_AI, "infra"),
                new Entry("Milvus", List.of("milvus"), TechnologyDomain.AGENTIC_AI, "infra"),
                new Entry("Qdrant", List.of("qdrant"), TechnologyDomain.AGENTIC_AI, "infra"),
                new Entry("FAISS", List.of("faiss"), TechnologyDomain.AGENTIC_AI, "infra")
        );
    }
}

package com.am.mcp.tools;

import com.am.mcp.client.JournalApiClient;
import com.am.mcp.config.AmMcpProperties;
import com.am.mcp.util.ResponseHelper;
import com.am.mcp.util.UserIdResolver;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Trade Journal domain MCP read tools — backed by am-trade-management-service /v1/journal/*.
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "am.tools.journal", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class JournalTools {

    private final JournalApiClient journalApiClient;
    private final AmMcpProperties props;
    private final ResponseHelper response;

    @Tool(name = "get_journal_entries", description = """
            [journal] List the authenticated user's trade journal entries with optional filters.
            Use this when asked: "Show my trade journal", "List my journal entries for RELIANCE".
            """)
    @CircuitBreaker(name = "am-trade", fallbackMethod = "entriesFallback")
    public String getJournalEntries(
            @ToolParam(description = "Optional user ID (ignored when JWT sub is present).", required = false) String userId,
            @ToolParam(description = "Optional stock symbol filter.", required = false) String symbol,
            @ToolParam(description = "Optional entry status filter.", required = false) String status,
            @ToolParam(description = "Max entries to return (default 20).", required = false) Integer limit) {
        try {
            String uid = UserIdResolver.resolve(userId, props);
            return response.toJson(journalApiClient.getUserEntries(uid, symbol, status, limit));
        } catch (Exception e) {
            return response.errorJson("get_journal_entries", e);
        }
    }

    public String entriesFallback(String u, String sym, String st, Integer l, Exception e) {
        return response.unavailable("am-trade (journal entries)");
    }

    @Tool(name = "get_journal_summary", description = """
            [journal] Get overall trade journal summary metrics for the user.
            Use this when asked: "Summarize my trade journal", "How is my journaling progress?"
            """)
    @CircuitBreaker(name = "am-trade", fallbackMethod = "summaryFallback")
    public String getJournalSummary(
            @ToolParam(description = "Optional user ID.", required = false) String userId) {
        try {
            String uid = UserIdResolver.resolve(userId, props);
            return response.toJson(journalApiClient.getSummary(uid));
        } catch (Exception e) {
            return response.errorJson("get_journal_summary", e);
        }
    }

    public String summaryFallback(String u, Exception e) {
        return response.unavailable("am-trade (journal summary)");
    }

    @Tool(name = "get_mistake_summary", description = """
            [journal] Analyze recurring trading mistakes from the user's journal.
            Use this when asked: "What mistakes do I repeat?", "Show my trading mistake summary."
            """)
    @CircuitBreaker(name = "am-trade", fallbackMethod = "mistakesFallback")
    public String getMistakeSummary(
            @ToolParam(description = "Optional user ID.", required = false) String userId) {
        try {
            String uid = UserIdResolver.resolve(userId, props);
            return response.toJson(journalApiClient.getMistakeSummary(uid));
        } catch (Exception e) {
            return response.errorJson("get_mistake_summary", e);
        }
    }

    public String mistakesFallback(String u, Exception e) {
        return response.unavailable("am-trade (journal mistakes)");
    }

    @Tool(name = "get_journal_lessons", description = """
            [journal] Get lessons learned recorded in the user's trade journal.
            Use this when asked: "What lessons have I learned from my trades?", "Show my journal lessons."
            """)
    @CircuitBreaker(name = "am-trade", fallbackMethod = "lessonsFallback")
    public String getJournalLessons(
            @ToolParam(description = "Optional user ID.", required = false) String userId) {
        try {
            String uid = UserIdResolver.resolve(userId, props);
            return response.toJson(journalApiClient.getLessons(uid));
        } catch (Exception e) {
            return response.errorJson("get_journal_lessons", e);
        }
    }

    public String lessonsFallback(String u, Exception e) {
        return response.unavailable("am-trade (journal lessons)");
    }

    @Tool(name = "get_journal_adherence", description = """
            [journal] Get plan adherence metrics from the user's trade journal.
            Use this when asked: "Am I following my trading plan?", "Show my plan adherence."
            """)
    @CircuitBreaker(name = "am-trade", fallbackMethod = "adherenceFallback")
    public String getJournalAdherence(
            @ToolParam(description = "Optional user ID.", required = false) String userId) {
        try {
            String uid = UserIdResolver.resolve(userId, props);
            return response.toJson(journalApiClient.getAdherence(uid));
        } catch (Exception e) {
            return response.errorJson("get_journal_adherence", e);
        }
    }

    public String adherenceFallback(String u, Exception e) {
        return response.unavailable("am-trade (journal adherence)");
    }

    @Tool(name = "get_journal_report_card", description = """
            [journal] Get the user's overall trade journal report card.
            Use this when asked: "Show my trading report card", "Grade my trading discipline."
            """)
    @CircuitBreaker(name = "am-trade", fallbackMethod = "reportCardFallback")
    public String getJournalReportCard(
            @ToolParam(description = "Optional user ID.", required = false) String userId) {
        try {
            String uid = UserIdResolver.resolve(userId, props);
            return response.toJson(journalApiClient.getReportCard(uid));
        } catch (Exception e) {
            return response.errorJson("get_journal_report_card", e);
        }
    }

    public String reportCardFallback(String u, Exception e) {
        return response.unavailable("am-trade (journal report card)");
    }
}

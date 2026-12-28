package com.retailstore.feedback.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.retailstore.feedback.model.EnhancedFeedback;
import com.retailstore.feedback.model.FeedbackEntry;
import com.retailstore.feedback.model.FeedbackSummary;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Service for processing feedback data and enhancing it with AI insights.
 */
@Service
public class FeedbackService {
    private static final String SENTIMENT_FILE_PATH = "sentiment_feedback_output.txt";
    private static final Pattern FEEDBACK_PATTERN = Pattern.compile("Feedback #(\\d+)");
    private static final Pattern CUSTOMER_PATTERN = Pattern.compile("Customer:\\s*(.+)");
    private static final Pattern DEPARTMENT_PATTERN = Pattern.compile("Department:\\s*(.+)");
    private static final Pattern DATE_PATTERN = Pattern.compile("Date:\\s*(.+)");
    private static final Pattern COMMENT_PATTERN = Pattern.compile("Comment:\\s*(.+)");
    private static final Pattern SENTIMENT_PATTERN = Pattern.compile("Sentiment:\\s*(.+)");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    private GeminiService geminiService;

    private List<EnhancedFeedback> enhancedFeedbackCache;

    /**
     * Reads feedback data from the sentiment analysis output file.
     *
     * @return list of feedback entries
     * @throws IOException if the file cannot be read
     */
    public List<FeedbackEntry> readFeedbackData() throws IOException {
        List<FeedbackEntry> entries = new ArrayList<>();

        try (BufferedReader reader = new BufferedReader(new FileReader(SENTIMENT_FILE_PATH))) {
            StringBuilder entryText = new StringBuilder();
            String line;
            boolean inDetailedSection = false;

            while ((line = reader.readLine()) != null) {
                if (line.contains("## Detailed Feedback Entries")) {
                    inDetailedSection = true;
                    continue;
                }

                if (!inDetailedSection) {
                    continue;
                }

                if (line.trim().isEmpty() && !entryText.isEmpty()) {
                    FeedbackEntry entry = parseFeedbackEntry(entryText.toString());
                    if (entry != null) {
                        entries.add(entry);
                    }
                    entryText.setLength(0);
                } else {
                    entryText.append(line).append('\n');
                }
            }

            if (!entryText.isEmpty()) {
                FeedbackEntry entry = parseFeedbackEntry(entryText.toString());
                if (entry != null) {
                    entries.add(entry);
                }
            }
        }

        return entries;
    }

    private FeedbackEntry parseFeedbackEntry(String text) {
        Matcher idMatcher = FEEDBACK_PATTERN.matcher(text);
        if (!idMatcher.find()) {
            return null;
        }

        FeedbackEntry entry = new FeedbackEntry();
        entry.setId(Integer.parseInt(idMatcher.group(1)));
        setField(text, CUSTOMER_PATTERN, entry::setCustomer);
        setField(text, DEPARTMENT_PATTERN, entry::setDepartment);
        setField(text, DATE_PATTERN, entry::setDate);
        setField(text, COMMENT_PATTERN, entry::setComment);
        setField(text, SENTIMENT_PATTERN, entry::setSentiment);
        return entry;
    }

    private void setField(String text, Pattern pattern, java.util.function.Consumer<String> setter) {
        Matcher matcher = pattern.matcher(text);
        if (matcher.find()) {
            setter.accept(matcher.group(1));
        }
    }

    /**
     * Enhances each feedback entry with a category and actionable insight.
     *
     * @return enhanced feedback entries
     * @throws IOException if the feedback file cannot be read
     */
    public synchronized List<EnhancedFeedback> getEnhancedFeedback() throws IOException {
        if (enhancedFeedbackCache != null) {
            return enhancedFeedbackCache;
        }

        List<EnhancedFeedback> enhancedEntries = new ArrayList<>();
        for (FeedbackEntry entry : readFeedbackData()) {
            enhancedEntries.add(enhanceFeedback(entry));
        }

        enhancedFeedbackCache = enhancedEntries;
        return enhancedEntries;
    }

    private EnhancedFeedback enhanceFeedback(FeedbackEntry entry) {
        EnhancedFeedback enhancedEntry = new EnhancedFeedback(entry);
        String prompt = String.format("""
                You are an AI assistant specialized in customer feedback analysis.
                Analyze the following customer feedback and:
                1. Categorize the feedback into one of these categories: Product Quality, Customer Service, Store Experience, Website/App, Delivery, Price/Value, Inventory/Stock, or Other.
                2. Provide a specific actionable insight or recommendation based on the feedback.

                Format your response as JSON with two fields: "category" and "actionableInsight".
                Keep your response concise but insightful.

                Customer Feedback:
                Comment: %s
                Department: %s
                Sentiment: %s
                """, entry.getComment(), entry.getDepartment(), entry.getSentiment());

        String response = geminiService.generateContent(prompt);
        JsonNode json;
        try {
            json = objectMapper.readTree(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Gemini returned invalid feedback enhancement JSON", e);
        }

        JsonNode category = json.path("category");
        JsonNode insight = json.path("actionableInsight");
        if (!category.isTextual() || !insight.isTextual()) {
            throw new IllegalStateException(
                    "Gemini response must contain textual category and actionableInsight fields");
        }

        enhancedEntry.setCategory(category.textValue());
        enhancedEntry.setActionableInsight(insight.textValue());
        return enhancedEntry;
    }

    /**
     * Generates a dashboard summary of feedback data.
     *
     * @return feedback summary
     * @throws IOException if the feedback file cannot be read
     */
    public FeedbackSummary generateFeedbackSummary() throws IOException {
        List<EnhancedFeedback> allFeedback = getEnhancedFeedback();
        FeedbackSummary summary = new FeedbackSummary();
        summary.setTotalFeedback(allFeedback.size());
        summary.setSentimentCounts(countBy(allFeedback, EnhancedFeedback::getSentiment));
        summary.setCategoryCounts(countBy(allFeedback, EnhancedFeedback::getCategory));
        summary.setDepartmentCounts(countBy(allFeedback, EnhancedFeedback::getDepartment));

        List<EnhancedFeedback> recentFeedback = allFeedback.stream()
                .sorted(Comparator.comparing(EnhancedFeedback::getId).reversed())
                .limit(5)
                .collect(Collectors.toList());
        summary.setRecentFeedback(recentFeedback);
        return summary;
    }

    private Map<String, Integer> countBy(
            List<EnhancedFeedback> feedback, java.util.function.Function<EnhancedFeedback, String> classifier) {
        Map<String, Integer> counts = new HashMap<>();
        for (EnhancedFeedback entry : feedback) {
            counts.merge(classifier.apply(entry), 1, Integer::sum);
        }
        return counts;
    }
}

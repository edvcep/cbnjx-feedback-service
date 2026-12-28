package com.retailstore.feedback.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;

/**
 * Service for interacting with Google's Gemini AI using REST API.
 */
@Service
public class GeminiService {

    @Value("${gemini.api-key}")
    private String apiKey;

    private final RestTemplate restTemplate = new RestTemplate();
    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final String GEMINI_API_URL =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent";

    /**
     * Sends a prompt to Gemini and returns the response.
     *
     * @param prompt the prompt to send to Gemini
     * @return the response from Gemini
     */
    public String generateContent(String prompt) {
        ObjectNode requestBody = objectMapper.createObjectNode();
        ArrayNode contents = requestBody.putArray("contents");
        ObjectNode content = contents.addObject();
        content.putArray("parts").addObject().put("text", prompt);

        ObjectNode generationConfig = objectMapper.createObjectNode();
        generationConfig.put("temperature", 0.7);
        generationConfig.put("maxOutputTokens", 1024);
        requestBody.set("generationConfig", generationConfig);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        String url = GEMINI_API_URL + "?key=" + apiKey;
        HttpEntity<String> request = new HttpEntity<>(requestBody.toString(), headers);
        ResponseEntity<String> response = restTemplate.exchange(
                url,
                HttpMethod.POST,
                request,
                String.class
        );

        if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
            throw new IllegalStateException("Gemini returned an empty or unsuccessful response");
        }

        try {
            JsonNode candidates = objectMapper.readTree(response.getBody()).path("candidates");
            JsonNode text = candidates.path(0).path("content").path("parts").path(0).path("text");
            if (text.isMissingNode() || !text.isTextual()) {
                throw new IllegalStateException("Gemini response did not contain generated text");
            }
            return text.asText();
        } catch (IOException e) {
            throw new IllegalStateException("Could not parse Gemini response", e);
        }
    }

    /**
     * Verifies the API connection by sending a simple prompt.
     */
    public void testConnection() {
        String response = generateContent("Say 'Hello, World!' if you can hear me.");
        System.out.println("Gemini API Test Response: " + response);
    }
}

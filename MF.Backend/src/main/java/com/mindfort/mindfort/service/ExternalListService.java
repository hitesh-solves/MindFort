package com.mindfort.mindfort.service;

import jakarta.annotation.PostConstruct;
import com.mindfort.mindfort.entity.ExternalListSetting;
import com.mindfort.mindfort.repository.ExternalListSettingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.Writer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Caches official OISD, URLhaus and StevenBlack domain data and exposes it to the
 * block-rule engine. Every source is optional, attributed and independently disableable.
 */
@Service
public class ExternalListService {

    private static final Logger log = LoggerFactory.getLogger(ExternalListService.class);
    private static final String USER_AGENT = "MindFort/1.0 (domain filtering; cached updates)";
    private static final Pattern DOMAIN = Pattern.compile(
            "^(?=.{1,253}$)[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$");
    private static final Pattern HTTP_ERROR_CODE = Pattern.compile("HTTP\\s+(\\d{3})");
    private static final Pattern URLHAUS_URL_FIELD = Pattern.compile("\"url\"\\s*:\\s*\"([^\"]+)\"");
    private static final Set<String> SKIP_HOSTS = Set.of(
            "localhost", "localhost.localdomain", "broadcasthost", "ip6-localhost", "ip6-loopback",
            "local", "broadcast", "allhosts", "0.0.0.0", "127.0.0.1", "::1"
    );

    private static final List<SourceDefinition> SOURCES = List.of(
            new SourceDefinition("oisd", "OISD big", "external_ad_tracker", "text",
                    "OISD by Stephan van Ruth, GPLv3 (https://oisd.nl)"),
            new SourceDefinition("urlhaus", "URLhaus recent URLs", "external_threat", "json",
                    "abuse.ch URLhaus; attribution required (https://urlhaus.abuse.ch)"),
            new SourceDefinition("stevenblack", "StevenBlack hosts", "external_ad_tracker", "text",
                    "StevenBlack hosts, MIT License (https://github.com/StevenBlack/hosts)"),
            new SourceDefinition("sb-porn", "StevenBlack adult hosts", "external_adult", "text",
                    "StevenBlack hosts porn alternate, MIT License (https://github.com/StevenBlack/hosts)"),
            new SourceDefinition("sb-gambling", "StevenBlack gambling hosts", "external_gambling", "text",
                    "StevenBlack hosts gambling alternate, MIT License (https://github.com/StevenBlack/hosts)")
    );

    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "mindfort-external-lists");
        thread.setDaemon(true);
        return thread;
    });

    private final ConcurrentHashMap<String, Set<String>> threatDomains = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> adTrackerDomains = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> adultDomains = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> gamblingDomains = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, SourceStatus> statuses = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Boolean> runtimeEnabled = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> lastAttempt = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private ExternalListSettingRepository settingRepository;

    @Value("${mindfort.external-lists.enabled:true}")
    private boolean globalEnabled;

    @Value("${mindfort.external-lists.cache-dir:./data/external-lists}")
    private String cacheDir;

    @Value("${mindfort.external-lists.initial-delay-ms:60000}")
    private long initialDelayMs;

    @Value("${mindfort.external-lists.min-refresh-interval-minutes:30}")
    private long minRefreshIntervalMinutes;

    @Value("${mindfort.external-lists.max-download-bytes:26214400}")
    private int maxDownloadBytes;

    @Value("${mindfort.external-lists.connect-timeout-ms:5000}")
    private int connectTimeoutMs;

    @Value("${mindfort.external-lists.read-timeout-ms:15000}")
    private int readTimeoutMs;

    @Value("${mindfort.external-lists.enforce-threat:true}")
    private boolean enforceThreat;

    @Value("${mindfort.external-lists.enforce-ad-tracker:true}")
    private boolean enforceAdTracker;

    @Value("${mindfort.external-lists.oisd.enabled:true}")
    private boolean oisdEnabled;

    @Value("${mindfort.external-lists.oisd.url:https://big.oisd.nl/domainswild}")
    private String oisdUrl;

    @Value("${mindfort.external-lists.urlhaus.enabled:true}")
    private boolean urlhausEnabled;

    @Value("${mindfort.external-lists.urlhaus.url:https://urlhaus-api.abuse.ch/v1/urls/recent/}")
    private String urlhausUrl;

    @Value("${mindfort.external-lists.urlhaus.auth-key:}")
    private String urlhausAuthKey;

    @Value("${mindfort.external-lists.stevenblack.enabled:true}")
    private boolean stevenblackEnabled;

    @Value("${mindfort.external-lists.stevenblack.url:https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts}")
    private String stevenblackUrl;

    @Value("${mindfort.external-lists.sb-porn.enabled:true}")
    private boolean sbPornEnabled;

    @Value("${mindfort.external-lists.sb-porn.url:https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn/hosts}")
    private String sbPornUrl;

    @Value("${mindfort.external-lists.sb-gambling.enabled:true}")
    private boolean sbGamblingEnabled;

    @Value("${mindfort.external-lists.sb-gambling.url:https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/gambling/hosts}")
    private String sbGamblingUrl;

    private HttpClient httpClient;
    private Path cacheDirectory;

    @PostConstruct
    public void initialize() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, connectTimeoutMs)))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.cacheDirectory = resolveCacheDirectory();
        for (SourceDefinition definition : SOURCES) {
            statuses.put(definition.id(), defaultStatus(definition));
        }
        loadPersistedSettings();
    }

    private void loadPersistedSettings() {
        if (settingRepository == null) {
            return;
        }
        for (ExternalListSetting setting : settingRepository.findAll()) {
            if (setting != null && setting.getSourceId() != null
                    && SOURCES.stream().anyMatch(s -> s.id().equalsIgnoreCase(setting.getSourceId()))) {
                runtimeEnabled.put(setting.getSourceId().toLowerCase(), setting.isEnabled());
            }
        }
        for (SourceDefinition definition : SOURCES) {
            statuses.put(definition.id(), defaultStatus(definition));
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void scheduleInitialRefresh() {
        if (!globalEnabled || initialDelayMs < 0) {
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                Thread.sleep(initialDelayMs);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
            refreshAll();
        }, executor);
    }

    @Scheduled(cron = "${mindfort.external-lists.refresh-cron:0 15 1 * * *}")
    public void scheduledRefresh() {
        if (globalEnabled) {
            refreshAll();
        }
    }

    public List<SourceStatus> refreshAll() {
        for (SourceDefinition definition : SOURCES) {
            refresh(definition.id(), false);
        }
        return status();
    }

    public synchronized SourceStatus refresh(String sourceId, boolean force) {
        SourceDefinition definition = findDefinition(sourceId);
        boolean enabled = sourceEnabled(definition.id());
        if (!globalEnabled || !enabled) {
            clearSource(definition);
            updateStatus(definition, false, 0, null, null,
                    isUrlhaus(definition) && hasNoUrlhausKey()
                            ? "URLHAUS_AUTH_KEY is required" : null);
            return statuses.get(definition.id());
        }

        Instant now = Instant.now();
        Instant previousAttempt = lastAttempt.get(definition.id());
        long minimumMinutes = Math.max(0, minRefreshIntervalMinutes);
        if (!force && previousAttempt != null
                && previousAttempt.plus(Duration.ofMinutes(minimumMinutes)).isAfter(now)
                && !statuses.get(definition.id()).missing()) {
            return statuses.get(definition.id());
        }
        lastAttempt.put(definition.id(), now);

        Path cacheFile = cacheFile(definition.id());
        Path metaFile = metaFile(definition.id());
        Properties meta = readMeta(metaFile);
        boolean hasCache = false;
        if (cacheFile != null && Files.exists(cacheFile)) {
            try {
                hasCache = Files.size(cacheFile) > 0;
            } catch (IOException ignored) {
                hasCache = false;
            }
        }

        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(sourceUrl(definition.id())))
                    .timeout(Duration.ofMillis(Math.max(1000, readTimeoutMs)))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", isJson(definition) ? "application/json" : "text/plain, */*");
            if (isUrlhaus(definition)) {
                request.header("Auth-Key", urlhausAuthKey);
            }
            String etag = meta.getProperty("etag");
            String lastModified = meta.getProperty("lastModified");
            if (etag != null && !etag.isBlank()) request.header("If-None-Match", etag);
            if (lastModified != null && !lastModified.isBlank()) request.header("If-Modified-Since", lastModified);

            HttpResponse<InputStream> response = httpClient.send(
                    request.GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream stream = response.body()) {
                int statusCode = response.statusCode();
                if (statusCode == 304 && hasCache) {
                    Set<String> cached = parseContent(definition, Files.readAllBytes(cacheFile));
                    storeSource(definition, cached);
                    meta.setProperty("lastCheckedAt", String.valueOf(System.currentTimeMillis()));
                    writeMeta(metaFile, meta);
                    updateStatus(definition, true, cached.size(),
                            parseEpoch(meta.getProperty("fetchedAt")), Instant.now(), null);
                    return statuses.get(definition.id());
                }
                if (statusCode < 200 || statusCode >= 300) {
                    throw new IOException("HTTP " + statusCode);
                }
                byte[] payload = readLimited(stream, maxDownloadBytes);
                Set<String> domains = parseContent(definition, payload);
                if (domains.isEmpty()) {
                    throw new IOException("Empty response");
                }
                if (cacheFile != null) Files.write(cacheFile, payload);
                long epoch = System.currentTimeMillis();
                meta.setProperty("fetchedAt", String.valueOf(epoch));
                meta.setProperty("lastCheckedAt", String.valueOf(epoch));
                String responseEtag = response.headers().firstValue("etag").orElse("");
                String responseModified = response.headers().firstValue("last-modified").orElse("");
                if (!responseEtag.isBlank()) meta.setProperty("etag", responseEtag);
                else meta.remove("etag");
                if (!responseModified.isBlank()) meta.setProperty("lastModified", responseModified);
                else meta.remove("lastModified");
                writeMeta(metaFile, meta);
                storeSource(definition, domains);
                updateStatus(definition, true, domains.size(), Instant.ofEpochMilli(epoch), Instant.now(), null);
            }
        } catch (Exception ex) {
            Set<String> cached = Set.of();
            if (hasCache && cacheFile != null) {
                try {
                    cached = parseContent(definition, Files.readAllBytes(cacheFile));
                } catch (Exception cacheEx) {
                    // A corrupt cache is treated as no cache.
                }
            }
            storeSource(definition, cached);
            String error = safeError(ex);
            updateStatus(definition, !cached.isEmpty(), cached.size(),
                    parseEpoch(meta.getProperty("fetchedAt")), Instant.now(), error);
            log.warn("[MindFort Lists] {} refresh failed: {}", definition.id(), error);
        }
        return statuses.get(definition.id());
    }

    public List<SourceStatus> status() {
        List<SourceStatus> result = new ArrayList<>();
        for (SourceDefinition definition : SOURCES) {
            result.add(statuses.getOrDefault(definition.id(), defaultStatus(definition)));
        }
        return List.copyOf(result);
    }

    @Transactional
    public SourceStatus setEnabled(String sourceId, boolean enabled) {
        SourceDefinition definition = findDefinition(sourceId);
        boolean keyBlocked = isUrlhaus(definition) && hasNoUrlhausKey();
        boolean effectiveEnabled = enabled && !keyBlocked;
        persistEnabled(definition.id(), effectiveEnabled);
        if (keyBlocked) {
            runtimeEnabled.put(definition.id(), false);
            updateStatus(definition, false, 0, null, null, "URLHAUS_AUTH_KEY is required");
            return statuses.get(definition.id());
        }
        runtimeEnabled.put(definition.id(), effectiveEnabled);
        if (enabled) {
            return refresh(definition.id(), true);
        }
        clearSource(definition);
        updateStatus(definition, false, 0, null, null, null);
        return statuses.get(definition.id());
    }

    private void persistEnabled(String sourceId, boolean enabled) {
        if (settingRepository == null) {
            return;
        }
        ExternalListSetting setting = settingRepository.findById(sourceId)
                .orElseGet(() -> new ExternalListSetting(sourceId, enabled));
        setting.setEnabled(enabled);
        setting.setUpdatedAt(Instant.now());
        settingRepository.save(setting);
    }

    public boolean enforceThreat() {
        return enforceThreat;
    }

    public boolean enforceAdTracker() {
        return enforceAdTracker;
    }

    public boolean matchesThreat(String domain) {
        return matchingThreatSource(domain).isPresent();
    }

    public Optional<String> matchingThreatSource(String domain) {
        return findMatchingSource(threatDomains, domain);
    }

    public boolean matchesAdTracker(String domain) {
        return matchingAdTrackerSource(domain).isPresent();
    }

    public Optional<String> matchingAdTrackerSource(String domain) {
        return findMatchingSource(adTrackerDomains, domain);
    }

    public Optional<String> matchingAdultSource(String domain) {
        return findMatchingSource(adultDomains, domain);
    }

    /** Stable, enabled-only source snapshot for device clients. */
    public Map<String, List<String>> domainsForCategory(String category) {
        String wanted = category == null ? "" : category.trim();
        ConcurrentHashMap<String, Set<String>> sourceMap = switch (wanted) {
            case "external_adult" -> adultDomains;
            case "external_gambling" -> gamblingDomains;
            case "external_threat" -> threatDomains;
            case "external_ad_tracker" -> adTrackerDomains;
            default -> null;
        };
        if (sourceMap == null) return Map.of();
        Map<String, List<String>> snapshot = new java.util.LinkedHashMap<>();
        for (SourceDefinition definition : SOURCES) {
            if (!definition.category().equals(wanted) || !sourceEnabled(definition.id())) continue;
            Set<String> domains = sourceMap.get(definition.id());
            if (domains == null || domains.isEmpty()) continue;
            snapshot.put(definition.id(), domains.stream().sorted().toList());
        }
        return java.util.Collections.unmodifiableMap(snapshot);
    }

    public Optional<String> matchingGamblingSource(String domain) {
        return findMatchingSource(gamblingDomains, domain);
    }

    /** Parses plain domains, wildcard domains, Adblock syntax and hosts-file rows. */
    public static Set<String> parseDomains(String content) {
        Set<String> result = new HashSet<>();
        if (content == null || content.isBlank()) {
            return Set.of();
        }
        for (String line : content.split("\\R")) {
            String domain = extractDomain(line);
            if (domain != null) {
                result.add(domain);
            }
        }
        return Set.copyOf(result);
    }

    private Optional<String> findMatchingSource(ConcurrentHashMap<String, Set<String>> sourceMap, String rawDomain) {
        String domain = normalizeHost(rawDomain);
        if (domain == null) {
            return Optional.empty();
        }
        // Deterministic source ordering keeps matchedRule/attribution stable.
        for (SourceDefinition definition : SOURCES) {
            Set<String> domains = sourceMap.get(definition.id());
            if (domains == null || domains.isEmpty()) {
                continue;
            }
            String candidate = domain;
            while (true) {
                if (domains.contains(candidate)) {
                    return Optional.of(definition.label());
                }
                int dot = candidate.indexOf('.');
                if (dot < 0) {
                    break;
                }
                candidate = candidate.substring(dot + 1);
            }
        }
        return Optional.empty();
    }

    private Set<String> parseContent(SourceDefinition definition, byte[] payload) throws IOException {
        if (isJson(definition)) {
            return parseUrlhausJson(payload);
        }
        return parseDomains(new String(payload, StandardCharsets.UTF_8));
    }

    private Set<String> parseUrlhausJson(byte[] payload) {
        Set<String> result = new HashSet<>();
        String text = new String(payload, StandardCharsets.UTF_8);
        var matcher = URLHAUS_URL_FIELD.matcher(text);
        while (matcher.find()) {
            String rawUrl = matcher.group(1)
                    .replace("\\/", "/")
                    .replace("\\u0026", "&");
            String host = hostFromUrl(rawUrl);
            if (host != null) {
                result.add(host);
            }
        }
        return Set.copyOf(result);
    }

    private static String hostFromUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }
        try {
            String candidate = rawUrl.contains("://") ? rawUrl : "http://" + rawUrl;
            String host = URI.create(candidate).getHost();
            return normalizeHost(host);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String extractDomain(String rawLine) {
        if (rawLine == null) {
            return null;
        }
        String value = rawLine.trim();
        if (value.isEmpty() || value.startsWith("#") || value.startsWith("@@") || value.startsWith("!")) {
            return null;
        }
        if (value.startsWith("address=/")) {
            value = value.substring("address=/".length());
            int end = value.indexOf('/');
            if (end >= 0) value = value.substring(0, end);
        }
        int comment = value.indexOf('#');
        if (comment >= 0) value = value.substring(0, comment).trim();
        if (value.startsWith("||")) value = value.substring(2);
        int options = value.indexOf('$');
        if (options >= 0) value = value.substring(0, options);
        value = value.replaceFirst("^\\*\\.", "").replaceFirst("^\\*", "");
        int boundary = indexOfAny(value, "^/:");
        if (boundary >= 0) value = value.substring(0, boundary);
        if (value.contains(" ")) {
            String[] parts = value.trim().split("\\s+");
            if (parts.length < 2) return null;
            value = parts[parts.length - 1];
        }
        return normalizeHost(value);
    }

    private static String normalizeHost(String rawHost) {
        if (rawHost == null) {
            return null;
        }
        String value = rawHost.trim().toLowerCase(Locale.ROOT)
                .replaceFirst("^https?://", "")
                .replaceFirst("^www\\.", "")
                .replaceFirst("\\.$", "");
        if (value.isEmpty() || SKIP_HOSTS.contains(value) || isIpAddress(value)) {
            return null;
        }
        return DOMAIN.matcher(value).matches() ? value : null;
    }

    private static boolean isIpAddress(String value) {
        String[] parts = value.split("\\.");
        if (parts.length == 4) {
            return Arrays.stream(parts).allMatch(part -> part.matches("\\d{1,3}"));
        }
        return value.contains(":");
    }

    private static int indexOfAny(String value, String characters) {
        int found = -1;
        for (char c : characters.toCharArray()) {
            int index = value.indexOf(c);
            if (index >= 0 && (found < 0 || index < found)) found = index;
        }
        return found;
    }

    private static byte[] readLimited(InputStream stream, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = stream.read(buffer)) != -1) {
            total += read;
            if (total > limit) {
                throw new IOException("Download exceeds size limit");
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private void storeSource(SourceDefinition definition, Set<String> domains) {
        switch (definition.category()) {
            case "external_threat" -> {
                threatDomains.put(definition.id(), domains);
                adTrackerDomains.remove(definition.id());
                adultDomains.remove(definition.id());
                gamblingDomains.remove(definition.id());
            }
            case "external_adult" -> {
                adultDomains.put(definition.id(), domains);
                threatDomains.remove(definition.id());
                adTrackerDomains.remove(definition.id());
                gamblingDomains.remove(definition.id());
            }
            case "external_gambling" -> {
                gamblingDomains.put(definition.id(), domains);
                threatDomains.remove(definition.id());
                adTrackerDomains.remove(definition.id());
                adultDomains.remove(definition.id());
            }
            default -> {
                adTrackerDomains.put(definition.id(), domains);
                threatDomains.remove(definition.id());
                adultDomains.remove(definition.id());
                gamblingDomains.remove(definition.id());
            }
        }
    }

    private void clearSource(SourceDefinition definition) {
        threatDomains.remove(definition.id());
        adTrackerDomains.remove(definition.id());
        adultDomains.remove(definition.id());
        gamblingDomains.remove(definition.id());
    }

    private void updateStatus(SourceDefinition definition, boolean enabled, int count,
                              Instant fetchedAt, Instant checkedAt, String error) {
        SourceStatus status = new SourceStatus(
                definition.id(),
                definition.label(),
                definition.category(),
                enabled,
                count > 0,
                count,
                fetchedAt,
                checkedAt,
                definition.attribution(),
                sourceUrl(definition.id()),
                error
        );
        statuses.put(definition.id(), status);
    }

    private SourceStatus defaultStatus(SourceDefinition definition) {
        boolean enabled = sourceEnabled(definition.id());
        String error = isUrlhaus(definition) && hasNoUrlhausKey()
                ? "URLHAUS_AUTH_KEY is required" : null;
        return new SourceStatus(
                definition.id(), definition.label(), definition.category(), enabled, false, 0,
                null, null, definition.attribution(), sourceUrl(definition.id()), error);
    }

    private boolean sourceEnabled(String id) {
        if (!globalEnabled) return false;
        Boolean override = runtimeEnabled.get(id);
        if (override != null) return override;
        return switch (id) {
            case "oisd" -> oisdEnabled;
            case "urlhaus" -> urlhausEnabled && !hasNoUrlhausKey();
            case "stevenblack" -> stevenblackEnabled;
            case "sb-porn" -> sbPornEnabled;
            case "sb-gambling" -> sbGamblingEnabled;
            default -> false;
        };
    }

    private boolean hasNoUrlhausKey() {
        return urlhausAuthKey == null || urlhausAuthKey.isBlank();
    }

    private static boolean isUrlhaus(SourceDefinition definition) {
        return "urlhaus".equals(definition.id());
    }

    private static boolean isJson(SourceDefinition definition) {
        return "json".equals(definition.format());
    }

    private String sourceUrl(String id) {
        return switch (id) {
            case "oisd" -> oisdUrl;
            case "urlhaus" -> urlhausUrl;
            case "stevenblack" -> stevenblackUrl;
            case "sb-porn" -> sbPornUrl;
            case "sb-gambling" -> sbGamblingUrl;
            default -> "";
        };
    }

    private SourceDefinition findDefinition(String id) {
        return SOURCES.stream()
                .filter(source -> source.id().equalsIgnoreCase(id == null ? "" : id.trim()))
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                        "Unknown external list source."));
    }

    private Path resolveCacheDirectory() {
        Path configured;
        try {
            configured = Path.of(cacheDir == null || cacheDir.isBlank() ? "./data/external-lists" : cacheDir);
            Files.createDirectories(configured);
            return configured;
        } catch (Exception ex) {
            try {
                Path fallback = Path.of(System.getProperty("java.io.tmpdir"), "mindfort-external-lists");
                Files.createDirectories(fallback);
                log.warn("[MindFort Lists] Cache directory unavailable; using a temporary directory.");
                return fallback;
            } catch (IOException nested) {
                log.warn("[MindFort Lists] Cache directory unavailable; downloads will still update memory.");
                return null;
            }
        }
    }

    private Path cacheFile(String id) {
        return cacheDirectory == null ? null : cacheDirectory.resolve(id + ".txt");
    }

    private Path metaFile(String id) {
        return cacheDirectory == null ? null : cacheDirectory.resolve(id + ".properties");
    }

    private Properties readMeta(Path path) {
        Properties properties = new Properties();
        if (path == null || !Files.exists(path)) {
            return properties;
        }
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (Exception ignored) {
            // A malformed metadata file only disables conditional requests.
        }
        return properties;
    }

    private void writeMeta(Path path, Properties properties) {
        if (path == null) {
            return;
        }
        try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            properties.store(writer, "MindFort external list cache metadata");
        } catch (IOException ex) {
            log.warn("[MindFort Lists] Could not write cache metadata ({}).", ex.getClass().getSimpleName());
        }
    }

    private static Instant parseEpoch(String value) {
        try {
            return Instant.ofEpochMilli(Long.parseLong(value));
        } catch (Exception ex) {
            return null;
        }
    }

    private static String safeError(Exception exception) {
        if (exception instanceof IOException && exception.getMessage() != null) {
            var matcher = HTTP_ERROR_CODE.matcher(exception.getMessage());
            if (matcher.find()) {
                return "HTTP " + matcher.group(1);
            }
        }
        return exception.getClass().getSimpleName();
    }

    private record SourceDefinition(
            String id,
            String label,
            String category,
            String format,
            String attribution
    ) {
    }

    /** Value-free status for the authenticated status API. */
    public record SourceStatus(
            String id,
            String label,
            String category,
            boolean enabled,
            boolean loaded,
            int domainCount,
            Instant fetchedAt,
            Instant lastCheckedAt,
            String attribution,
            String sourceUrl,
            String lastError
    ) {
        public boolean missing() {
            return !loaded;
        }
    }
}

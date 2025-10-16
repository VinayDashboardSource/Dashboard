package com.allianz.dashboard;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

import javax.net.ssl.SSLException;

import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import com.allianz.dashboard.ExcelAppender;
import com.allianz.dashboard.dto.ReportData;


@Service
public class ExternalApiService {
	
	@Autowired
	DashboardRepo repo;

    // ========= configurable knobs =========
    private static final int MAX_RETRIES   = 4;                 // per-call retries
    private static final Duration BACKOFF  = Duration.ofSeconds(3);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(90);
    private static final Duration POLL_EVERY   = Duration.ofSeconds(5);
    private static final int      POLL_MAX     = 60;            // 5 minutes
    private static int consFlag=0;
    private static boolean cacheFlag=false;

    private static final Logger log = LoggerFactory.getLogger(ExternalApiService.class);
    private final ObjectMapper mapper = new ObjectMapper();

    // ========= config =========
 // 5th API timeout/retry controls (match your SoapUI counters)
    @Value("${fifth.maxTimeoutRetries:3}") private int MAX_TIMEOUT_RETRIES;
    @Value("${fifth.retryBackoffMillis:3000}") private long FIFTH_RETRY_BACKOFF_MS;
    //@Value("${rundeck.baseUrl}")   private String baseUrl;      // e.g. https://azlrundeck-test.azlifem.azl.pvt/api/38
    @Value("${rundeck.host}")      private String host;         // e.g. azlrundeck-test.azlifem.az1.pvt
    @Value("${rundeck.apiVersion}") private String apiVer;       // e.g. 38
    @Value("${rundeck.secApiVersion}") private String secApiVer; // e.g. 50
    @Value("${rundeck.project}")   private String project;      // e.g. alipngqa3   
    @Value("${rundeck.token}")     private String token;        // project token
    @Value("${rundeck.mainJobUuid}") private String mainJobUuid;
   // @Value("${rundeck.jobUuid}")   private String jobUuid; 
    
 // ===== DB config =====
	/*
	 * @Value("${db.serverName}") private String dbServerName;
	 * 
	 * @Value("${db.dbName}") private String dbName;
	 * 
	 * @Value("${db.table}") private String dbTable;
	 * 
	 * @Value("${db.username}") private String dbUser;
	 * 
	 * @Value("${db.password}") private String dbPass;
	 * 
	 * @Value("${app.env.label:default}") private String envLabel;
	 */
    
    //Date
    @Value("${startoffset}") private int startoffset; 
    @Value("${endoffset}") private int endoffset; 
    
 // FileName
    @Value("${rundeck.filename}") private String filePath;
     
    // Build a JDBC URL (adjust encrypt/trust flags to your infra policy)
	/*
	 * private String jdbcUrl() { return "jdbc:sqlserver://" + dbServerName +
	 * ":1433;" + "databaseName=" + dbName + ";" +
	 * "encrypt=true;trustServerCertificate=true;loginTimeout=30;"; }
	 */
	/*
	 * private java.sql.Connection openConn() throws Exception { // Load driver once
	 * (safe to call repeatedly)
	 * Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver"); return
	 * java.sql.DriverManager.getConnection(jdbcUrl(), dbUser, dbPass); }
	 */
    
    private WebClient webClient;

    // ========= setup =========
    @PostConstruct
    void init() {
        HttpClient httpClient = HttpClient.create().secure(t -> {
            try {
                t.sslContext(SslContextBuilder.forClient()
                    .trustManager(InsecureTrustManagerFactory.INSTANCE)
                    .build());
            } catch (SSLException e) {
                throw new RuntimeException(e);
            }
        });

        this.webClient = WebClient.builder()
            .clientConnector(new ReactorClientHttpConnector(httpClient))
            .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            // Rundeck accepts X-Rundeck-Auth-Token; keep also query token for endpoints that require it
            .defaultHeader("X-Rundeck-Auth-Token", token)
            .codecs(c -> c.defaultCodecs().maxInMemorySize(10 * 1024 * 1024)) // 10 MB
            .build();
    }
    private String postWithRetry(String url) {
        int attempt = 0;
        RuntimeException last = null;
        while (attempt++ < MAX_RETRIES) {
            try {
                String body = webClient.post()
                    .uri(url)
                    // Rundeck accepts an empty body. Send 0-byte body explicitly:
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{}")
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, r ->
                        r.bodyToMono(String.class).defaultIfEmpty("")
                         .flatMap(b -> Mono.error(new RuntimeException("HTTP " + r.statusCode() + " body=" + b))))
                    .bodyToMono(String.class)
                    .timeout(HTTP_TIMEOUT)
                    .block();
     
                if (body == null || body.trim().isEmpty())
                    throw new RuntimeException("Empty body");
                return body;
            } catch (Exception e) {
                last = new RuntimeException("POST failed (attempt " + attempt + "): " + mask(url), e);
                log.warn(last.getMessage());
                sleep(BACKOFF.multipliedBy(attempt));
            }
        }
        throw last;
    }

    // ========= orchestrator =========
    /** Full happy-path: 1) run job, 2) poll short output to extract cycle date, 3) list executions, 4) poll state, 5) stream step output.
     *  The method validates each hop and stops early if something is missing.
     * @throws JsonProcessingException 
     * @throws JsonMappingException 
     */
    public String runJobThenFetchOutput(String jobType,String jobUuid, int stepIndex, LinkedHashMap<String,ReportData> subJobList) throws JsonMappingException, JsonProcessingException {
        // 1) Start job (retry)
    	String runUrl = UriComponentsBuilder
    		    .fromHttpUrl("https://" + host)
    		    .path("/api/{ver}/job/{job}/executions")
    		    .queryParam("authtoken", token)  // keep if your server expects it; header is already set too
    		    .queryParam("max", 1)
    		    .build(apiVer, mainJobUuid)
    		    .toString();
    	//runUrl = "https://azlrundeck-prd-enterprise.azlifem.azl.pvt/api/38/job/726d77da-18d7-4a58-88f4-85acf76fb135/run?authtoken=" + token;
    	log.info("POST run URL (forced) = {}", runUrl);
		String startResp = postWithRetry(runUrl);   // <-- use POST here
		if (isBlank(startResp)) {
		    log.error("First API returned empty response. Aborting.");
		    return "";
		}
		long executionId = extractExecutionId(startResp);
		log.info("Started job. executionId={}", executionId);
        System.out.println("First API Response" + startResp);
        try {
       	 
            Thread.sleep(25_000); // 10 seconds

         } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

         }
    // 2) Poll /execution/{id}/output until status != running (quick status)
       /* String status = "running";
        int attempts = 0;
        Duration sleep = Duration.ofSeconds(5);
        while ("running".equalsIgnoreCase(status) && attempts++ < POLL_MAX) {
            String execUrl = UriComponentsBuilder
                .fromHttpUrl("https://" + host)
                .path("/api/{job}/execution/{id}/output")
                .queryParam("authtoken", token)
                .build(apiVer, executionId)
                .toString();
            System.out.println("second url---->"+execUrl);
            //execUrl = baseUrl + "/execution/" + executionId + "/output" + "?authtoken=Dv2j3CiqwnelAjUnVoAtXe7W56GEk6ZM";
            //System.out.println("Second URL: " + execUrl);
            String execResp = getWithRetry(execUrl);
            if (isBlank(execResp)) {
                log.warn("Second API empty body (attempt {}). Will retry after backoff.", attempts);
                sleep(BACKOFF);
                continue;
            }
            status = getFirstText(execResp, "status", "execution.status");
            if ("running".equalsIgnoreCase(status)) sleep(POLL_EVERY);
            System.out.println("Second API Response" + execResp);
        }*/
        
         // 3) Fetch full output (for cycle date)
        String outUrl = UriComponentsBuilder
            .fromHttpUrl("https://" + host)
            .path("/api/{ver}/execution/{id}/output")
            .queryParam("format", "json")
            .queryParam("authtoken", token)
            .build(apiVer, executionId)
            .toString();
        System.out.println("Second URL: " + outUrl);
        //outUrl = baseUrl + "/execution/" + executionId + "/output?format=json"; 
        String outResp = getWithRetry(outUrl);
        if (isBlank(outResp)) {
            log.error("Second API (full output) returned empty. Aborting.");
            return "";
        }
        
        try { Thread.sleep(30_000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
        
           System.out.println("Second API Response" + outResp );
           String prettyTable = formatOutputAsTable(outResp);
           System.out.println("Second API Response" + prettyTable);
        // Extract cycleDateWithTime
        String cycleDateRaw = findCycleDateWithTime(outResp);
        System.out.println("cycle raw date" + cycleDateRaw);
        if (isBlank(cycleDateRaw)) {
            log.error("cycleDateWithTime not found in output. Aborting.");
            return "";
        }
        String begin = formatToUtcIso(cycleDateRaw,Duration.ofDays(startoffset));
        System.out.println("start Date" + begin);
        String end   = formatToUtcIso(cycleDateRaw, Duration.ofDays(endoffset));
        System.out.println("End date" + end);        
       
        // 4) Third API: list executions for job+window
        URI listUri = UriComponentsBuilder
            .fromHttpUrl("https://" + host)
            .path("/api/{ver}/project/{proj}/executions")
            .queryParam("begin", begin)
            .queryParam("end", end)
            .queryParam("authtoken", token)
            .queryParam("jobIdListFilter", jobUuid)
            .queryParam("format", "json")
            .build(apiVer, project);
        log.info("3rd API URL: {}", mask(listUri.toString()));

        String thirdResp = getWithRetry(listUri.toString());
        if (isBlank(thirdResp)) {
            log.error("Third API returned empty. Aborting.");
            return "";
        }
        List<Long> execIds = parseExecutionIdsFromThirdApi(thirdResp);
        if (execIds.isEmpty()) {
            log.error("Third API returned no executions for given window/job. Aborting.");
            return "";
        }
        //Long latestExecId = execIds.get(0);
        
        Collections.reverse(execIds);
        for (long latestExecId : execIds) {
        	log.info("Latest execId from 3rd API = {}", latestExecId);
       
        // 5) Fourth API: poll state until completed
        ExecutionStateResult finalState = pollExecutionStateUntilDone(latestExecId, POLL_EVERY, POLL_MAX);
        if (!finalState.completed) {
            log.error("Fourth API never reached completed=true (state={}). Aborting.", finalState.execState);
            return "";
        }
        JsonNode fourth;
        try {
            fourth = mapper.readTree(finalState.rawJson);
        } catch (Exception e) {
            throw new RuntimeException("Fourth API JSON parse failed", e);
        }
        
     // (A) Skip if execution state missing/invalid ó like Groovyís ìGroovy Script - Skip Executionî
        if (shouldSkipExecution(fourth)) {
            log.warn("Execution state not available; skipping downstream calls.");
            return "SKIPPED";
        }
         
        // (B) DB insert for parent job once
        String cycleDate = cycleDateRaw;  // from earlier (or null)
        String execIdStr = String.valueOf(latestExecId);
         
        // For parent job name, you can pass third API JSON (which had executions[].job.name)
        
        try {
        	JsonNode thirdJson = mapper.readTree(thirdResp);
			upsertParentJobOnce(execIdStr, thirdJson, fourth, cycleDate);
		} catch (Exception e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}
       //System.out.println("Fourth API Response" + fourth);
    
    
  // --- (A) gather ALL stepCtx values from 4th JSON, in step order ---
     List<String> stepCtxs = collectAllStepCtxInOrder(fourth);

     // --- (B) constants mirrored from Groovy "counters" ---
     final int MAX_TIMEOUT_RETRIES = 3;         // your ${#TestCase#MaxTimeOutCounter}
     int timeoutCounter = 0;                    // your ${#TestCase#TimeOutCounter}

     // parent job + cycle/env formatting the same way you already do:
     final String parentJobName = mapper.readTree(thirdResp)
             .path("executions").path(0).path("job").path("name").asText("-");
     final String cycleDateMMDDYYYY = toMMDDYYYY(cycleDate);      // your helper
     final String envLabel = currentEnvLabel();                   // your helper

     // We'll collect rows first, then write them ONCE:
     //List<ExcelRow> rowsForThisExecution = new ArrayList<>();
     BufferedWriter writer = null;
     BufferedWriter writer1 = null;
     try {
         
    	writer = new BufferedWriter(new FileWriter("C:/vinay/rundecklog.txt"));
    	writer1 = new BufferedWriter(new FileWriter("C:/vinay/rundecklog1.txt"));
         //System.out.println("Data written successfully to " + filePath);
     } catch (IOException e) {
         e.printStackTrace();
     }

     for (int i = stepIndex; i < stepCtxs.size(); i++) {
         final String sc = stepCtxs.get(i);
         
         StepCheckResult check = pickStepCtx(fourth, i);
         if (check.stepCtx == null) {             
             if(jobType.equalsIgnoreCase("first")) {
            	 return ("SKIPFOROTHJOB^"+i);
             }
             else {
	             //stepIndex=i;
	             continue;
             }
         }
         /*else if(check.stepCtx == null) {
        	 log.info("Skipping Excel insert for steptx is null", sc);
        	 continue;
         }*/
         // (C) “/2..6” rule – skip only if it ENDS with /2~/6
         if (shouldSkipInsertForStepCtx(sc)) {
             log.info("Skipping Excel insert for stepCtx={} per /2..6 rule", sc);
             //continue;
         }

         // (D) times + state for this step from 4th JSON
         StepTimes times = extractTimesFromStateByStepCtx(fourth, sc,begin);
         String serverNode = resolveServerNode(fourth);
         String jobStatus = findJobStatusForStepCtx(fourth, serverNode, sc);
         jobStatus = normalizeStatus(jobStatus);      // SUCCESS/FAIL/UNKNOWN

         // (E) 5th URL and fetch with 504 retries (like your Groovy)
         String fifthUrl = buildFifthUrl("https://" + host, apiVer, execIdStr, sc, token);
         Timestamp timestamp = new Timestamp(System.currentTimeMillis());
      // Define the output format
	     SimpleDateFormat outputFormat = new SimpleDateFormat("MM/dd/yyyy");
	
	     String loadFileName="";
	 	 Date d=new Date(times.cycleDate);
	 	 loadFileName=filePath+"_"+new SimpleDateFormat("MMddyyyy").format(d)+".csv";
         String fifthBody = null;
         timeoutCounter = 0;
         while (true) {
        	// Convert Timestamp to String
        	 String formattedDate = null;

             fifthBody = fetchStepwiseDetailsOnce(fifthUrl);  // a single GET
             //System.out.println("5th API Response" + fifthBody);
             try {
				writer.write("Start----"+fifthBody);
			} catch (IOException e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
			}
             //try { Thread.sleep(10_000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
             if (fifthBody == null || fifthBody.isBlank()) {
                 log.warn("5th API returned empty body for {}", sc);
                 break; // we’ll still add a row with "-" subjob so you see something
             }
             if (fifthBody.contains("504 Gateway Time-out")) {
                 timeoutCounter++;
                 if (timeoutCounter <= MAX_TIMEOUT_RETRIES) {
                     log.warn("5th API 504 for {}, retry {}/{}", sc, timeoutCounter, MAX_TIMEOUT_RETRIES);
                     try { Thread.sleep(3_000); } catch (InterruptedException ignored) {}
                     continue;  // retry
                 } else {
                     // Groovy throws after setting TimeOutFlag=true – reflect that:
                     throw new RuntimeException("504 Gateway Time Out Error for StepCTX: " + sc + " !");
                 }
             }
             // got a non-504 body -> proceed
             break;
         }
        //System.out.println("5th API Response" + fifthBody);
        //try { Thread.sleep(10_000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
         // (F) derive sub-job from the 5th body (same rules as Groovy)
         String subJob = "-";
         if (fifthBody != null && !fifthBody.isBlank()) {
             JsonNode fifthJson = mapper.readTree(fifthBody);
             try {
 				writer1.write("start--->"+fifthJson.toString());
 			} catch (IOException e) {
 				// TODO Auto-generated catch block
 				e.printStackTrace();
 			}
             subJob = deriveSubJobFromEntries(fifthJson);
             if(subJob.equalsIgnoreCase("cycle Y")) subJob="Cycle Y-B-LB-A-U-R-Q";
         }
         if((subJob=="-")||(subJob.equalsIgnoreCase("Sleep"))) continue;
         //subJobList.add(subJob);
         
         //if((subJob=="-")||(jobStatus.equalsIgnoreCase("FAIL"))||(jobStatus.equalsIgnoreCase("FAILED"))||(subJobList.contains(subJob))) continue;
         //subJobList.add(subJob);
         
         try {
        	 //String formattedDate = outputFormat.format(times.start);        	 
        	 
             //String startTs = convertISOTOCST(times.start.toString());//output.format(d);             
             //String endTs = convertISOTOCST(times.end.toString()); //output.format(d1);             
             //String formattedDate = convertCycDate(times.start.toString());
        	 ReportData entity=new ReportData();        	 
        	
             //DashboardEntity entity= new DashboardEntity();
             entity.setAdmin_system("ALIPNG");
             entity.setCycle_date(times.cycleDate);
             entity.setJob_start_date(times.start);
             entity.setJob_end_date(times.end);
             entity.setDuration(times.durationText);
             entity.setJob_step_name(subJob);
             entity.setFailure_detail("");
             entity.setStatus(jobStatus);
             entity.setJob_stream_name("Core");
             entity.setLoadedFilename(loadFileName);
             entity.setParentJobName(parentJobName);
             //repo.save(entity);
             boolean skipInsert=false;
             if(subJobList.containsKey(subJob)) {
            	 if (subJobList.get(subJob).getStatus().equalsIgnoreCase("SUCCESS")) skipInsert=true;
             }
             if (!skipInsert) subJobList.put(subJob+sc, entity);
             
			/*ExcelAppender.appendSubJobRow(
					    "ALIPNG",
					    cycleDateMMDDYYYY,
					    parentJobName,
					    subJob,
					    times.start,
					    times.end,
					    false,            // MultiStream
					    jobStatus,
					    "NULL",           // StepCtx
					    "NULL",           // StepCount
					    times.durationText,
					    envLabel,
					    execIdStr,
					    times.cycleDate,
					    loadFileName
					);*/
		} catch (Exception e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}
     }
     // --- (H) after the loop, append ALL rows once ---
    
         
         //System.out.println("✓ Wrote  sub-job rows to Excel for exec " + execIdStr);
    
  
     }
        
        return "OK";
    }
   

    // ========= low-level helpers =========
    /** Returns true if the execution-state JSON looks invalid/missing and we should skip. */
    private boolean shouldSkipExecution(JsonNode executionStateJson) {
        if (executionStateJson == null || executionStateJson.isEmpty()) return true;
     
        // Your Groovy used substring check "Execution State ID does not exist"
        // Keep the same behavior + a few structural checks.
        String asText = executionStateJson.toString();
        if (asText.contains("Execution State ID does not exist")) return true;
     
        // If it lacks both "completed" and "nodes" completely, also treat as missing
        boolean hasCompleted = !executionStateJson.path("completed").isMissingNode();
        boolean hasNodes = executionStateJson.has("nodes") && executionStateJson.path("nodes").size() > 0;
        return !(hasCompleted || hasNodes);
    }

    /** Insert parent job metadata if Exec_ID not present yet. Mirrors the Groovy logic. */

    private void upsertParentJobOnce(

            String execId,

            JsonNode runListOrRunJson,           // to read parent job name if you have it here

            JsonNode executionStateJson,         // 4th API JSON (state)

            String cycleDate                      // your parsed cycle date (or null)

    ) throws Exception {
     
        if (execId == null || execId.isBlank()) {

            log.warn("ExecId is blank; skip DB insert.");

            return;

        }
     
        // parent job name (Groovy: executions[idx].job.name). Try both shapes:

        String parentJob =

            runListOrRunJson.path("execution").path("job").path("name").asText(null);

        if (parentJob == null) {

            // If the 3rd-API list was used, it might be in executions[0].job.name

            JsonNode executions = runListOrRunJson.path("executions");

            if (executions.isArray() && executions.size() > 0) {

                parentJob = executions.get(0).path("job").path("name").asText(null);

            }

        }

        if (parentJob == null) parentJob = "-";
     
        // start/end time in ISO; compute Timestamp + duration text like Groovy

        String startIso = executionStateJson.path("startTime").asText(null);

        String endIso   = executionStateJson.path("endTime").asText(null);
     
        java.sql.Timestamp tsStart = parseIsoToTimestamp(startIso);

        java.sql.Timestamp tsEnd   = parseIsoToTimestamp(endIso);

       // String durationToStore     = computeDurationText(tsStart, tsEnd);  // "X Min Y.SS Sec" or "NA"
     
        String execStatus = executionStateJson.path("executionState").asText("NA");

       // String env = envLabel; // equivalent to SoapUI selected env
     

        System.out.println("? Write parent job row to Excel");

    } 
     
    private java.sql.Timestamp parseIsoToTimestamp(String iso) {

        if (iso == null || iso.isBlank() || "null".equalsIgnoreCase(iso)) return null;

        // Rundeck returns ISO with offset; normalize to "yyyy-MM-dd HH:mm:ss.SSS"

        var odt = java.time.OffsetDateTime.parse(iso, java.time.format.DateTimeFormatter.ISO_DATE_TIME);

        var fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

        String s = odt.format(fmt);

        return java.sql.Timestamp.valueOf(s);

    }
     
    private String computeDurationText(java.sql.Timestamp start, java.sql.Timestamp end) {

        if (start == null || end == null) return "NA";

        long millis = end.getTime() - start.getTime();

        if (millis < 0) return "NA";

        long totalSeconds = millis / 1000;

        long minutes = totalSeconds / 60;

        double seconds = totalSeconds % 60;

        return minutes + " Min  " + new java.text.DecimalFormat("0.00").format(seconds) + " Sec";

    }
     
    /** Returns stepctx + jobStatus when the nodeís step at index is SUCCEEDED/FAILED; else returns nulls. */
    private StepCheckResult pickStepCtx(JsonNode executionStateJson, int stepIndex) {
        if (executionStateJson == null) return new StepCheckResult(null, null);
     
        String node = executionStateJson.path("serverNode").asText(null);
        if (node == null) return new StepCheckResult(null, null);
     
        JsonNode nodeSteps = executionStateJson.path("nodes").path(node);
        if (!nodeSteps.isArray() || stepIndex < 0 || stepIndex >= nodeSteps.size())
            return new StepCheckResult(null, null);
     
        JsonNode step = nodeSteps.get(stepIndex);
        String execState = step.path("executionState").asText("");
        if ("SUCCEEDED".equalsIgnoreCase(execState) || "FAILED".equalsIgnoreCase(execState)) {
            String stepCtx = step.path("stepctx").asText(null);
            return new StepCheckResult(stepCtx, execState);
        }
        return new StepCheckResult(null, null);
    }
     
    static class StepCheckResult {
        final String stepCtx;
        final String jobStatus;
        StepCheckResult(String stepCtx, String jobStatus) { this.stepCtx = stepCtx; this.jobStatus = jobStatus; }
    }
    /** GET with retries + backoff + error mapping + timeout. Returns body string (never null). */
    private String getWithRetry(String url) {
        int attempt = 0;
        RuntimeException last = null;
        while (attempt++ < MAX_RETRIES) {
            try {
                String body = webClient.get()
                    .uri(url)
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, r ->
                        r.bodyToMono(String.class).defaultIfEmpty("")
                         .flatMap(b -> Mono.error(new RuntimeException("HTTP " + r.statusCode() + " body=" + b))))
                    .bodyToMono(String.class)
                    .timeout(HTTP_TIMEOUT)
                    .block();

                if (isBlank(body)) throw new RuntimeException("Empty body");
                return body;
            } catch (Exception e) {
                last = new RuntimeException("GET failed (attempt " + attempt + "): " + mask(url), e);
                log.warn(last.getMessage());
                sleep(BACKOFF.multipliedBy(attempt)); // linear backoff; change to exponential if preferred
            }
        }
        throw last;
    }

    private static void sleep(Duration d) {
        try { Thread.sleep(d.toMillis()); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
    }

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }

    private static String mask(String url) {
        return url == null ? null : url.replaceAll("(?i)authtoken=[^&]+", "authtoken=***");
    }

    private String getFirstText(String raw, String... dotPaths) {
        try {
            JsonNode root = mapper.readTree(raw);
            for (String p : dotPaths) {
                JsonNode node = root;
                for (String s : p.split("\\.")) node = node.path(s);
                if (!node.isMissingNode() && !node.isNull()) return node.asText();
            }
            return null;
        } catch (Exception e) {
            throw new RuntimeException("JSON parse failed", e);
        }
    }

    private long extractExecutionId(String raw) {
        try {
            JsonNode root = mapper.readTree(raw);
            JsonNode idNode = root.path("id");
            if (!idNode.isMissingNode() && idNode.isNumber()) return idNode.asLong();
            JsonNode execId = root.path("execution").path("id");
            if (!execId.isMissingNode() && execId.isNumber()) return execId.asLong();
            throw new IllegalStateException("execution id not found in: " + raw);
        } catch (Exception e) {
            throw new RuntimeException("First API JSON parse failed", e);
        }
    }

    private String findCycleDateWithTime(String outJson) {
        try {
            JsonNode root = mapper.readTree(outJson);
            if (!root.has("entries") || !root.get("entries").isArray())
                return null;
            String latest = null;
            for (JsonNode e : root.get("entries")) {
                String log = e.path("log").asText("");
                int idx = log.indexOf("CycleDateWithTime=");
                if (idx >= 0) {
                    String digits = log.substring(idx + "CycleDateWithTime=".length())
                        .replaceAll("[^0-9]", "");
                    if (digits.length() >= 14) latest = digits.substring(0, 14); // yyyyMMddHHmmss
                }
            }
            return latest;
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse cycle date", e);
        }
    }

    private String formatToUtcIso(String yyyyMMddHHmmss) {
        return formatToUtcIso(yyyyMMddHHmmss, Duration.ZERO);
    }

    private String formatToUtcIso(String yyyyMMddHHmmss, Duration offset) {
        DateTimeFormatter inFmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
        LocalDateTime ldt = LocalDateTime.parse(yyyyMMddHHmmss, inFmt).plus(offset);
        return ldt.atOffset(ZoneOffset.UTC)
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'"));
    }

    static String enc(String v){ return URLEncoder.encode(v==null?"":v, StandardCharsets.UTF_8); }

    private String buildFifthUrl(String base, String apiVer, String execId, String stepCtx, String token) {
        return UriComponentsBuilder.fromHttpUrl(base)
            .path("/api/{ver}/execution/{id}/output")
            .queryParam("stepctx", stepCtx)           // 1/1 ? 1%2F1
            .queryParam("authtoken", token)
            .queryParam("format", "json")
            .build(apiVer, execId)
            .toString();
    }

    /** Parse finished step contexts from 4th API JSON. */
    static List<String> extractFinishedStepCtx(JsonNode fourthJson) {
        List<String> list = new ArrayList<>();
        JsonNode nodes = fourthJson.path("nodes");  // { "<server>": [ {executionState, stepctx}, ... ] }
        nodes.fields().forEachRemaining(e -> {
            JsonNode arr = e.getValue();
            if (arr != null && arr.isArray()) {
                for (JsonNode s : arr) {
                    String st = s.path("executionState").asText("");
                    if ("SUCCEEDED".equalsIgnoreCase(st) || "FAILED".equalsIgnoreCase(st)) {
                        String sc = s.path("stepctx").asText("");
                        if (!sc.isBlank()) list.add(sc);
                    }
                }
            }
        });
        return list;
    }

    /** Poll /api/{ver}/execution/{id}/state until completed or timeout. */
    private ExecutionStateResult pollExecutionStateUntilDone(Long executionId, Duration pollEvery, int maxAttempts) {
        if (executionId == null) throw new IllegalArgumentException("executionId is null");
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            URI uri = UriComponentsBuilder
                .fromHttpUrl("https://" + host)
                .path("/api/{ver}/execution/{id}/state")
                .queryParam("authtoken", token)
                .build(apiVer, executionId);

            String printable = mask(uri.toString());
            log.info("4th API poll {}/{}: {}", attempt, maxAttempts, printable);

            String body;
            try {
                body = getWithRetry(uri.toString());
            } catch (RuntimeException ex) {
                log.warn("4th API poll failed on attempt {}: {}", attempt, ex.getMessage());
                sleep(pollEvery);
                continue;
            }

            boolean completed = false;
            String execState = "";
            try {
                JsonNode root = mapper.readTree(body);
                completed = root.path("completed").asBoolean(false);
                execState  = root.path("executionState").asText("");
            } catch (Exception ignore) { /* keep defaults */ }

            log.info("executionId={} completed={} state={}", executionId, completed, execState);
            if (completed) return new ExecutionStateResult(true, execState, body);

            sleep(pollEvery);
        }
        return new ExecutionStateResult(false, "TIMEOUT", "{}");
    }

    /** Stream-parse big 5th-API payload and push rows to consumer (keeps memory small). */
    private void processFifthAsStream(String url, String stepCtx, String execId, Consumer<RowData> sink) {
        // fetch as bytes to bypass WebClient default 256 KB body-to-string limit
        byte[] bytes = null;
        int attempt = 0;
        while (attempt++ < MAX_RETRIES && (bytes == null || bytes.length == 0)) {
            try {
                bytes = webClient.get()
                    .uri(url)
                    .retrieve()
                    .onStatus(s -> !s.is2xxSuccessful(),
                        r -> r.bodyToMono(String.class).defaultIfEmpty("")
                              .flatMap(b -> Mono.error(new RuntimeException("5th API HTTP " + r.statusCode() + " body=" + b))))
                    .bodyToMono(byte[].class)
                    .timeout(HTTP_TIMEOUT)
                    .block();
            } catch (Exception e) {
                log.warn("5th API GET failed (attempt {}): {}", attempt, mask(url));
                sleep(BACKOFF.multipliedBy(attempt));
            }
        }
        if (bytes == null || bytes.length == 0) throw new RuntimeException("5th API returned empty body");

        try (InputStream is = new ByteArrayInputStream(bytes);
             JsonParser p = mapper.getFactory().createParser(is)) {
            if (p.nextToken() != JsonToken.START_OBJECT) return;
            int idx = 0;
            while (p.nextToken() != JsonToken.END_OBJECT) {
                String field = p.getCurrentName();
                if ("entries".equals(field) && p.nextToken() == JsonToken.START_ARRAY) {
                    while (p.nextToken() != JsonToken.END_ARRAY) {
                        JsonNode e = mapper.readTree(p);
                        sink.accept(new RowData(
                            stepCtx,                         // weíll reuse execState field to store execId or state if you prefer
                            execId,
                            idx++,
                            e.path("time").asText(""),
                            e.path("level").asText(""),
                            e.path("node").asText(""),
                            e.path("log").asText(e.path("message").asText(""))
                        ));
                    }
                } else {
                    p.skipChildren();
                }
            }
        } catch (Exception ex) {
            throw new RuntimeException("5th API stream parse failed", ex);
        }
    }

    // ---- tiny DTOs ----
    static class ExecutionStateResult {
        final boolean completed;
        final String  execState;
        final String  rawJson;
        ExecutionStateResult(boolean completed, String execState, String rawJson) {
            this.completed = completed; this.execState = execState; this.rawJson = rawJson;
        }
    }

    static class RowData {
        final String stepCtx, execState, time, level, node, message;
        final int index;
        RowData(String stepCtx, String execState, int index, String time, String level, String node, String message) {
            this.stepCtx = stepCtx; this.execState = execState; this.index = index;
            this.time = time; this.level = level; this.node = node; this.message = message;
        }
    }

    // ---- third API parser ----
    private List<Long> parseExecutionIdsFromThirdApi(String thirdRespJson) {
        List<Long> ids = new ArrayList<>();
        if (isBlank(thirdRespJson)) return ids;
        try {
            JsonNode root = mapper.readTree(thirdRespJson);
            JsonNode arr = root.path("executions");
            if (arr.isArray()) {
                for (JsonNode e : arr) {
                    JsonNode idNode = e.path("id");
                    if (!idNode.isMissingNode() && idNode.isNumber()) ids.add(idNode.asLong());
                }
            }
            return ids;
        } catch (Exception e) {
            throw new RuntimeException("Third API parse failed", e);
        }
    }
    private String formatOutputAsTable(String outJson) {
    	 
        try {

            JsonNode root = mapper.readTree(outJson);

            if (root.has("entries") && root.get("entries").isArray()) {

                StringBuilder sb = new StringBuilder();

                // Table header

                sb.append(String.format("%-10s %-25s %-7s %-50s%n",

                        "Step", "Time", "Level", "Message"));

                sb.append("=".repeat(95)).append("\n");

                // Table rows

                for (JsonNode e : root.get("entries")) {

                    String step = e.path("stepctx").asText("");

                    String time = e.path("absolute_time").asText("");

                    String level = e.path("level").asText("");

                    String log = e.path("log").asText("");

                    sb.append(String.format("%-10s %-25s %-7s %-50s%n",

                            step, time, level, log));

                }

                return sb.toString();

            }

            return outJson; // fallback: raw response

        } catch (Exception e) {

            throw new RuntimeException("Failed to parse/format JSON", e);

        }

     }
    /** GET 5th API with a retry when body contains "504 Gateway Time-out". */
    private String fetchStepwiseDetailsWithRetry(String url) {
        int tries = 0;
        while (true) {
            tries++;
            String body = webClient.get()
                .uri(url)
                .retrieve()
                .onStatus(s -> !s.is2xxSuccessful(), r ->
                    r.bodyToMono(String.class).defaultIfEmpty("")
                     .flatMap(b -> Mono.error(new RuntimeException("5th API HTTP " + r.statusCode() + " body=" + b))))
                .bodyToMono(String.class)
                .block();
     
            if (body == null) body = "";
            if (!body.contains("504 Gateway Time-out")) {
                return body; // success or a non-504 error body
            }
     
            // 504 body seen
            if (tries >= MAX_TIMEOUT_RETRIES) {
                log.error("5th API timed out {} times. Marking timeout flag and failing this sub step.", tries);
                throw new RuntimeException("5th API repeated gateway timeout");
            }
            log.warn("5th API 504 timeout (attempt {}/{}). Retrying...", tries, MAX_TIMEOUT_RETRIES);
            try { Thread.sleep(FIFTH_RETRY_BACKOFF_MS); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
        }
    }
   
    private boolean shouldSkipInsertForStepCtx(String stepCtx) {
        if (stepCtx == null) return false;
        return stepCtx.endsWith("/2") || stepCtx.endsWith("/3") || stepCtx.endsWith("/4")
            || stepCtx.endsWith("/5") || stepCtx.endsWith("/6");
    }
     
    private int safeInt(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }
    private void insertSubJobRow(
            String execId,
            String parentJobName,
            String subJob,
            StepTimes times,
            String jobState,
            boolean multipleJobStream,
            String env,
            String cycleDate
    ) throws Exception {
        if (execId == null || execId.isBlank()) return;
        if (subJob == null || subJob.isBlank()) subJob = "-";
    }
     
       /* try (java.sql.Connection conn = openConn()) {
            String sql = "INSERT INTO " + dbTable + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
            try (java.sql.PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1,  "ALIPNG Stream");
                ps.setString(2,  "ALIPNG-RUNDECK");
                ps.setString(3,  parentJobName == null ? "-" : parentJobName);
                ps.setString(4,  subJob);
                ps.setTimestamp(5, times.start);
                ps.setTimestamp(6, times.end);
                ps.setBoolean(7, multipleJobStream);
                ps.setString(8,  jobState == null ? "NA" : jobState);
                ps.setString(9,  "NULL");
                ps.setString(10, "NULL");
                ps.setString(11, times.durationText == null ? "NA" : times.durationText);
                ps.setString(12, env == null ? "default" : env);
                ps.setString(13, execId);
                ps.setString(14, cycleDate == null ? "NA" : cycleDate);
     
                int rows = ps.executeUpdate();
                log.info("Inserted {} sub-job row(s) for Exec_ID={} subJob={}", rows, execId, subJob);
            }
        } */
       /* ExcelAppender.appendRow(
        	    "ALIPNG",                           // Admin_System
        	    cycleDate == null ? "NA" : cycleDate, // Cycle_Date
        	    parentJobName,                      // Job_stream_name
        	    subJob,                             // SUB_JOB
        	    times.start,                        // START TIME
        	    times.end,                          // END TIME
        	    jobState == null ? "NA" : jobState, // STATUS
        	    "NULL",                             // FAILURE_DESC (replace if needed)
        	    execId                              // Exec_ID
        	);
        	System.out.println("? Sub-job row appended to Excel");
    } */
    /** Find the server node used by Rundeck state JSON; fallback to first node key. */
    private String resolveServerNode(JsonNode fourthJson) {
        String node = fourthJson.path("serverNode").asText(null);
        if (node != null && !node.isBlank()) return node;
     
        // fallback first key
        var it = fourthJson.path("nodes").fieldNames();
        return it.hasNext() ? it.next() : null;
    
    }
     
    private String findJobStatusForStepCtx(JsonNode fourthJson, String serverNode, String stepCtx) {
        JsonNode arr = fourthJson.path("nodes").path(serverNode);
        if (arr.isArray()) {
            for (JsonNode e : arr) {
                if (stepCtx.equals(e.path("stepctx").asText(""))) {
                    return e.path("executionState").asText("UNKNOWN");
                }
            }
        }
        return "UNKNOWN";
    }

    private String normalizeStatus(String s) {
        if (s == null) return "UNKNOWN";
        s = s.toUpperCase();
        if (s.equals("SUCCEEDED")) return "SUCCESS";
        if (s.equals("FAILED"))    return "FAIL";
        return "UNKNOWN";
    }
     
    private String toMMDDYYYY(String yyyymmddOrDigits) {
        // If you already have MM/dd/yyyy, return it. Otherwise adapt this to your input.
        // Example: from "20250820" -> "08/20/2025"
        if (yyyymmddOrDigits == null || yyyymmddOrDigits.length() < 8) return "";
        String y = yyyymmddOrDigits.substring(0,4);
        String m = yyyymmddOrDigits.substring(4,6);
        String d = yyyymmddOrDigits.substring(6,8);
        return m + "/" + d + "/" + y;
    }
     
    /** Optional: parse a simple failure reason from 5th JSON entries. */
    private String failureDescFromEntries(JsonNode fifthJson) {
        if (fifthJson == null) return "NULL";
        JsonNode entries = fifthJson.path("entries");
        if (!entries.isArray()) return "NULL";
        for (JsonNode e : entries) {
            String log = e.path("log").asText("");
            if (log.contains("Failed: NonZeroResultCode")) {
                return "NonZeroResultCode";
            }
            if (log.contains("Exception") || log.contains("ERROR")) {
                return log.length() > 200 ? log.substring(0, 200) : log;
            }
        }
        return "NULL";
    }
     
    private static class StepTimes {
        final String start;
        final String end;
        final String durationText;
        final String cycleDate;
        StepTimes(String s, String e, String c, String d) {
            this.start = s; this.end = e; this.durationText = d; this.cycleDate=c;
        }
    }
    private StepTimes extractTimesFromStateByStepCtx(JsonNode fourthJson, String stepCtx,String begin) {
        if (stepCtx == null || stepCtx.isBlank()) return new StepTimes(null, null,null, "NA");
        String[] parts = stepCtx.split("/");
        int a = Integer.parseInt(parts[0]) - 1;
        Integer b = parts.length > 1 ? Integer.parseInt(parts[1]) - 1 : null;
        Integer c = parts.length > 2 ? Integer.parseInt(parts[2]) - 1 : null;
        Integer d = parts.length > 3 ? Integer.parseInt(parts[3]) - 1 : null;

        JsonNode steps = fourthJson.path("steps");
        JsonNode n = steps;
        if (a >= 0 && a < steps.size()) n = steps.get(a); else return new StepTimes(null, null,null, "NA");

        // walk nested workflows the same way your Groovy does
        if (b != null) n = safe(n, "workflow","steps", b);
        if (c != null) n = safe(n, "workflow","steps", c);
        if (d != null) n = safe(n, "workflow","steps", d);
        if (n == null || n.isMissingNode()) return new StepTimes(null, null,null, "NA");

       String tsStart = convertISOTOCST(n.path("startTime").asText(null));
        String tsEnd   = convertISOTOCST(n.path("endTime").asText(null));
        String cycleDate = convertCycDate(begin);
        //String durText = "NA";
        String durMsStr = n.path("duration").asText(null);
        String durationText = "NA"; 
        // Duration calculation
        long durationMs=Long.parseLong(durMsStr);
        if(durationMs > 0) {
            DecimalFormat df = new DecimalFormat("00");
            long hours = durationMs / (60 * 60 * 1000);
            long remainingMillisecondsAfterHours = durationMs % (60 * 60 * 1000); 
            long minutes = remainingMillisecondsAfterHours / (60 * 1000);
            long remainingMillisecondsAfterMinutes = remainingMillisecondsAfterHours % (60 * 1000); 
            long seconds = remainingMillisecondsAfterMinutes / 1000;
            durationText = df.format(hours)+":"+df.format(minutes)+":"+df.format(seconds);
        }
		/*
		 * if (durMsStr != null && !durMsStr.equals("null") && !durMsStr.isBlank()) {
		 * try { long ms = Long.parseLong(durMsStr); long totalSec = ms / 1000; long min
		 * = totalSec / 60; double sec = totalSec % 60; durText =
		 * String.format("%d Min  %.2f Sec", min, (double)sec); } catch (Exception
		 * ignore) {} }
		 */
        return new StepTimes(tsStart, tsEnd, cycleDate, durationText);
    }
    private JsonNode safe(JsonNode base, String wf, String arr, int idx) {
        JsonNode x = base.path(wf).path(arr);
        return (x.isArray() && idx >= 0 && idx < x.size()) ? x.get(idx) : base;
    }
    private java.sql.Timestamp toTimestampOrNull(String iso) {
        if (iso == null || iso.isBlank() || "null".equals(iso)) return null;
        OffsetDateTime odt = OffsetDateTime.parse(iso, DateTimeFormatter.ISO_DATE_TIME);
        String out = odt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.[SSS]"));
        return java.sql.Timestamp.valueOf(out);
    }
    
    private String currentEnvLabel() {
        // Example: return value from a system property or config
        return System.getProperty("app.env", "default");
    }
 
    private List<String> collectAllStepCtxInOrder(JsonNode fourthJson) {
        List<String> out = new ArrayList<>();
        // prefer the server node (matches your Groovy)
        String node = resolveServerNode(fourthJson);
        JsonNode arr = fourthJson.path("nodes").path(node);
        if (arr.isArray()) {
            for (JsonNode e : arr) {
                String sc = e.path("stepctx").asText("");
                if (!sc.isBlank()) out.add(sc);
            }
        } else {
            // fallback: scan all nodes if serverNode not found
            fourthJson.path("nodes").fields().forEachRemaining(n -> {
                JsonNode a = n.getValue();
                if (a.isArray()) {
                    for (JsonNode e : a) {
                        String sc = e.path("stepctx").asText("");
                        if (!sc.isBlank()) out.add(sc);
                    }
                }
            });
        }
        return out;
    }
    
    private String fetchStepwiseDetailsOnce(String url) {
        return webClient.get()
            .uri(url)
            .retrieve()
            .onStatus(s -> !s.is2xxSuccessful(), r -> r.bodyToMono(String.class)
                .flatMap(b -> Mono.error(new RuntimeException("5th API HTTP " + r.statusCode() + " body=" + b))))
            .bodyToMono(String.class)
            .block(Duration.ofSeconds(120));
    }
    private String deriveSubJobFromEntries(JsonNode fifthJson) {
        if (fifthJson == null) return "-";
        JsonNode entries = fifthJson.path("entries");
        if (!entries.isArray()) return "-";
        boolean rateUpload = false,stagDateRange=false, integRetry = false, cycleFlag = false, commandFlag = false, dateRangeFlag = false , generateJob=false;
        int cycleCounter = 0;
        String job="";
        //consFlag=false;

        if (entries.size() == 0) return "Sleep";

        for (JsonNode e : entries) {
            String log = e.path("log").asText("");
            String logHtml = e.path("loghtml").asText("");
           System.out.println("log response" + log);

            if (log.contains("<jobName>")) {
                job = between(log, "<jobName>", "</jobName>");
                System.out.println("------->"+job);
                if ("RateUploadJob".equals(job)) rateUpload = true;
                else if ("IntegFailureRetryJob".equals(job)) integRetry = true;
                else if ("StagingDateRangeJob".equals(job)) stagDateRange=true;
                else if (!("StagingDateRangeJob".equals(job))&&(job.startsWith("Staging"))) dateRangeFlag = true;
                else if ("GenerateTimeBasedLettersJob".equals(job)) generateJob = true;
                else if (job.startsWith("Staging") ) return job;     // matches your break cases
                else continue;
            } 
            else if (log.contains("<commandName>")) {
                String cmd = between(log, "<commandName>", "</commandName>");
                commandFlag=true;
                if ("ADHOCCVQ".equals(cmd)) return "CVQQuoteType2Job";
                if ("cycle".equals(cmd)) { cycleFlag = true; continue; }
                continue;
            } 
			/*
			 * else if(!consFlag&&log.contains("Number of consumers in refreshing state")) {
			 * consFlag=true; continue; }
			 */
            //else 
			/*
			 * else if (log.contains("alipngprdgw")) { job= "getConsumerNumberJob-gateway";
			 * return job; }
			 */
            else if(log.contains("Total Number of Consumers")) {
            	job="getConsumerNumberJob";
            	return job;
            } else if (log.contains("@")) {                    // pure commands
                job = log.replace("@", "").replace("()", "");
                commandFlag = true;
                if(consFlag==0 && job.equals("serverInfoEndPoint.getStatus"))
                {
                	consFlag=1;
                	return "getConsumerNumberJob";
                }
                if(consFlag==1 && job.equals("serverInfoEndPoint.getStatus"))
                {
                	consFlag=2;
                	return "getConsumerNumberJob-gateway";
                }
                if(consFlag==2 && job.equals("serverInfoEndPoint.getStatus"))
                {
                	consFlag=3;
                	return job;
                }
                if(consFlag==3 && job.equals("serverInfoEndPoint.getStatus"))
                {
                	//consFlag=3;
                	return job+"-gateway";
                }
                if(cacheFlag && job.equals("refreshCacheEndPoint.refreshCache"))
                {
                	return "refreshCacheEndPoint.refreshCache-gateway";              	
                }
                
                if(!cacheFlag && job.equals("refreshCacheEndPoint.refreshCache"))
                {
                	cacheFlag=true;                	
                }
                
                return job;
                //continue;
            }
        else if (log.contains("see log /rundeck/fileshare") && !cycleFlag && !commandFlag) {
                // Sun Apr 9 ... cvq Job PASSED → pick "cvq"
                String left = log.split(" see log /rundeck/fileshare")[0];
                String[] toks = left.split(" ");
                for (int i = 0; i < toks.length; i++) {
                    if ("Job".equalsIgnoreCase(toks[i]) && i > 0) {
                        job = toks[i-1];
                        return "cvq".equalsIgnoreCase(job) ? "Cycle Q" : job;
                    }
                }
            } else if (rateUpload && log.contains("<jobParameters>")) {
                String p = between(log, "<jobParameters>", "</jobParameters>");
                //System.out.println("job---"+job+"---->jobpara--->"+p);
                String[] parts = p.split(",");
                if (parts.length > 1) {
                    String[] kv = parts[1].split("=");
                    if (kv.length == 2) {
                        String v = kv[1].replace("Matrix-Cell-", "").replace(".xlsx", "");
                        return "RateUploadJob - " + v + " - Daily";
                    }
                }
                
            } else if (generateJob && log.contains("<jobParameters>")) {
                String p = between(log, "<jobParameters>", "</jobParameters>");
                return job+" "+getKeyParameter("includeSpecificLetters", p);
                //System.out.println("job---"+job+"---->jobpara--->"+p);
                /*String[] parts = p.split(",");
                if (parts.length > 1) {
                    String[] kv = parts[1].split("=");
                    if (kv.length == 2) {
                        String v = kv[1];
                        return job + " "+ v ;
                    }
                }*/} 
            else if (dateRangeFlag && log.contains("<jobParameters>")) {
                String p = between(log, "<jobParameters>", "</jobParameters>");
                System.out.println("stag---"+p);
                String parVal=getKeyParameter("group_name", p);
                System.out.println("parVal---"+parVal);
                if(parVal.equalsIgnoreCase("STG_CONTINUOUS")) {
                   String jobNam=job.substring(0, job.length()-3);
                   return jobNam+"PeriodicUpdateJob";
                   }
                if(p.contains("periodicCheckData")) {
                	return job+"periodicCheckData";
                }
                return job;
                }
            else if (stagDateRange && log.contains("<jobParameters>")){
            	String p = between(log, "<jobParameters>", "</jobParameters>");
            	System.out.println("P---"+p+"  stagDateRange----"+stagDateRange);
            	String parVal=getKeyParameter("group_name", p);
                 System.out.println("parVal---"+parVal);
                 if(parVal.equalsIgnoreCase("Daily_Product_Matrices")) {
                    //String jobNam=job.substring(0, job.length()-3);
                    return job.replace("Staging",parVal);
                    }
              
                return job;
            }
            else if (cycleFlag && log.contains("<cycleSwitches>")) {
                String cs = between(log, "<cycleSwitches>", "</cycleSwitches>");
                job = (cycleCounter == 0) ? "cycle " + cs : cs;
                cycleCounter++;
                if (cycleCounter == 4) return job;
                // otherwise keep scanning to concatenate like your Groovy
                return job;  // usually you break once composed
            } else if (log.contains("CYCLEQ_EOM = true")) {
                return "Cycle Q (EOM Second Execution)";
            } else if (log.contains("/job/sqlQuery-cvs/")) {
                return "Runs sqlQuery-csv Jenkins job";
            } 
            else if (log.contains("/job/insert-query/")) {
                return "Runs insert-query Jenkins job";
            }else if (integRetry && log.contains("<jobParameters>")) {
                String p = between(log, "<jobParameters>", "</jobParameters>");
                String[] parts = p.split(",");
                if (parts.length > 3) {
                    String[] kv = parts[3].split("=");
                    if (kv.length == 2) {
                        String v = kv[1];
                        return "IssuePacket".equals(v) ? "IssuePacketRetryJob" : "IntegrationRetryJob - " + v;
                    }
                }
            } else if (log.contains("not found by name")) {
                // Job [GenerateChildContractEventNotificationsJob] not found by name, project: ...
                int l = log.indexOf('['), r = log.indexOf(']');
                if (l >= 0 && r > l) return log.substring(l+1, r);
            } else if (log.contains("I do NOT run today based on my frequency of businessday")) {
                return "I do NOT run today based on my frequency of businessday";
            } else if (log.contains("<cycleSwitches>") && !cycleFlag) {      // failed cycle
                String cs = between(log, "<cycleSwitches>", "</cycleSwitches>");
                return "cycle " + cs;
            } else if (log.contains("Failed: NonZeroResultCode")) {
                return "Sleep";
            } else if (log.contains("Deploy folder path")) {
                return "Site logs";
            } 
			/*
			 * else if (log.contains("6120190e-ba80-461d-ae42-d5fca5d632f6")) { return
			 * "Trigger-ADFPipeline-pl_ALIP_Cycle_Date_Check"; }
			 */
            
            else if (log.contains("99-adhoc-lica-sql")) {
                return "CVQTerminatingPolicyRequestJob";
            } 
            
            else if (logHtml.contains("Key Value Data")) {
                return "Get current date";
            }
            //else {
            	 //System.out.println("log response" + log);
           // }
        }
        //if(commandFlag) return job;
        return "-";
    }
    private String between(String s, String a, String b) {
        int i = s.indexOf(a); if (i < 0) return s;
        int j = s.indexOf(b, i + a.length()); if (j < 0) return s;
        return s.substring(i + a.length(), j);
    }
    public String convertISOTOCST(String isoDateTimeString)
    {
    	  // 1. Define the ISO 8601 string (e.g., UTC time)
        //String isoDateTimeString = "2025-09-08T02:15:35.3790217Z"; // Example: 10:30 AM UTC on Sept 10, 2024

        // 2. Parse the ISO 8601 string into an Instant
        Instant instant = Instant.parse(isoDateTimeString);

        // 3. Define the target time zone (CST - America/Chicago)
        ZoneId cstZone = ZoneId.of("America/Chicago");

        // 4. Convert the Instant to ZonedDateTime in the target time zone
        ZonedDateTime cstDateTime = instant.atZone(cstZone);

        // 5. Format the ZonedDateTime for display (optional)
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM/dd/yyyy hh:mm:ss a");
        String formattedCstDateTime = cstDateTime.format(formatter);

        return formattedCstDateTime;
    }
    
    public String convertCycDate(String isoDateTimeString)
    {
    	  // 1. Define the ISO 8601 string (e.g., UTC time)
        //String isoDateTimeString = "2025-09-08T02:15:35.3790217Z"; // Example: 10:30 AM UTC on Sept 10, 2024

        // 2. Parse the ISO 8601 string into an Instant
        Instant instant = Instant.parse(isoDateTimeString);

        // 3. Define the target time zone (CST - America/Chicago)
        ZoneId cstZone = ZoneId.of("America/Chicago");

        // 4. Convert the Instant to ZonedDateTime in the target time zone
        ZonedDateTime cstDateTime = instant.atZone(cstZone);

        // 5. Format the ZonedDateTime for display (optional)
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM/dd/yyyy");
        String formattedCstDateTime = cstDateTime.format(formatter);

        return formattedCstDateTime;

    }
    public String getKeyParameter(String key, String input) {
    	 
    	String value = "";
    	 
    	        int startIndex = input.indexOf(key);
    	        if (startIndex != -1) {
    	            startIndex += key.length();
    	            int endIndex = input.indexOf(",", startIndex);
    	            if (endIndex == -1) {
    	                endIndex = input.length();
    	            }
    	            value = input.substring(startIndex+1, endIndex);
    	        }
    	 
    	return value;
    	 
    	}
    
    public void exportReportData(LinkedHashMap<String,ReportData> reportObj)
    {
    	try {
    	for(Map.Entry<String, ReportData> entry : reportObj.entrySet()) {
    		ReportData obj=entry.getValue();
    	DashboardEntity entity= new DashboardEntity();
        entity.setAdmin_system(obj.getAdmin_system());
        entity.setCycle_date(obj.getCycle_date());
        entity.setJob_start_date(obj.getJob_start_date());
        entity.setJob_end_date(obj.getJob_end_date());
        entity.setDuration(obj.getDuration());
        entity.setJob_step_name(obj.getJob_step_name());
        entity.setFailure_detail("");
        entity.setStatus(obj.getStatus());
        entity.setJob_stream_name(obj.getJob_stream_name());
        entity.setLoadedFilename(obj.getLoadedFilename());
        //entity.setParentJobName(parentJobName);
        repo.save(entity);		
        //subJobList.put(subJob, entity);
        
		ExcelAppender.appendSubJobRow(
				    "ALIPNG",
				    obj.getCycle_date(),
				    obj.getParentJobName(),
				    obj.getJob_step_name(),
				    obj.getJob_start_date(),
				    obj.getJob_end_date(),
				    false,            // MultiStream
				    obj.getStatus(),
				    "NULL",           // StepCtx
				    "NULL",           // StepCount
				    obj.getDuration(),
				    "",
				    "",
				    obj.getCycle_date(),
				    obj.getLoadedFilename()
				);
    	}
    	}
    	catch(Exception e) {
    		System.out.println(e);
    	}

    }

}

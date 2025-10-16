package com.allianz.dashboard;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.Date;

public final class ExcelAppender {

    public static final String DEFAULT_FILE_PREFIX = "ALIPNG_CORE_CYCLE_DATA";

    public static synchronized void appendParentRow(
            String adminSystem,
            String cycleDate,
            String parentJob,
            String subJob,
            String start,
            String end,
            boolean multiStream,
            String status,
            String stepCtx,
            String stepCount,
            String durationText,
            String env,
            String execId,
            String cycleDateRaw,
            String outputFolderPath
    ) throws IOException {
        CsvRow row = new CsvRow(
                adminSystem,
                "ALIPNG",
                parentJob,
                subJob,
                start,
                end,
                multiStream,
                status,
                stepCtx,
                stepCount,
                durationText,
                env,
                execId,
                cycleDateRaw
        );

        appendRow(outputFolderPath, cycleDate, row);
    }

    public static synchronized void appendSubJobRow(
            String adminSystem,
            String cycleDate,
            String parentJob,
            String subJob,
            String start,
            String end,
            boolean multiStream,
            String status,
            String stepCtx,
            String stepCount,
            String durationText,
            String env,
            String execId,
            String cycleDateRaw,
            String outputFolderPath
    ) throws IOException {
        CsvRow row = new CsvRow(
                adminSystem,
                "Core",
                parentJob,
                subJob,
                start,
                end,
                multiStream,
                status,
                stepCtx,
                stepCount,
                durationText,
                env,
                execId,
                cycleDateRaw
        );

        appendRow(outputFolderPath, cycleDate, row);
    }

    private static void appendRow(String basePath, String cycleDate, CsvRow row) throws IOException {
        // Parse date in MM/dd/yyyy or MM-dd-yyyy format
    	try {
            // Parse date string (e.g., "09/25/2025")
           // Date d = new SimpleDateFormat("MM/dd/yyyy").parse(rowData.cycleDate);
            //String fileName = FILE_PREFIX + "_" + new SimpleDateFormat("MMddyyyy").format(d) + ".csv";
			//String fileName =basePath;
            Path filePath = Paths.get(basePath);
            boolean fileExists = Files.exists(filePath);

            try (BufferedWriter writer = Files.newBufferedWriter(filePath, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                if (!fileExists) {
                    writer.write(String.join(",", getHeader()));
                    writer.newLine();
                }

                writer.write(String.join(",", row.toCsv()));
                writer.newLine();
            }
        } catch (Exception e) {
            e.printStackTrace();
            throw new IOException("Failed to append row to CSV", e);
        }
		/*
		 * Date d; try { cycleDate = cycleDate.replace("-", "/"); d = new
		 * SimpleDateFormat("MM/dd/yyyy").parse(cycleDate); } catch (Exception e) {
		 * throw new
		 * IOException("❌ Invalid cycleDate format (expected MM/dd/yyyy or MM-dd-yyyy): "
		 * + cycleDate, e); }
		 */

		/*
		 * // Create filename String fileName = DEFAULT_FILE_PREFIX + "_" + new
		 * SimpleDateFormat("MMddyyyy").format(d) + ".csv";
		 * 
		 * // Ensure folder path is normalized Path dir =
		 * Paths.get(folderPath).toAbsolutePath().normalize();
		 * Files.createDirectories(dir);
		 * 
		 * Path csvFile = dir.resolve(fileName); boolean fileExists =
		 * Files.exists(csvFile);
		 * 
		 * // Logging System.out.println("Writing to CSV: " + csvFile);
		 * 
		 * // Prepare row and header String content = (fileExists ? "" : getHeader() +
		 * "\n") + row.toCsv() + "\n";
		 * 
		 * // Append using NIO (more reliable than FileWriter) Files.write(csvFile,
		 * content.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE,
		 * StandardOpenOption.APPEND);
		 */    }
//Admin_System	Cycle_Date	Job_stream_name	SUB_JOB	START TIME	END TIME	Duration	STATUS	FAILURE_DETAILS	OLD
    private static String getHeader() {
        return String.join(",", new String[]{
                "Admin_System",
                "Cycle_Date",
                "Job_stream_name",
               // "ParentJob",
                "SUB_JOB",
                "START TIME",
                "END TIME",
               // "MultiStream",
               
               // "StepCtx",
               // "StepCount",
                "Duration",
                "STATUS",
                "FAILURE_DETAILS"
                //"Env",
               // "Exec_ID",
                
        });
    }

    private static class CsvRow {
        String stream, source, parentJob, subJob, start, end;
        boolean multiStream;
        String state, stepCtx, stepCount, durationText, env, execId, cycleDate;

        CsvRow(String stream, String source,
               String parentJob, String subJob,
               String start, String end,
               boolean multiStream, String state,
               String stepCtx, String stepCount,
               String durationText, String env,
               String execId, String cycleDate) {

            this.stream = stream;
            this.source = source;
            this.parentJob = parentJob;
            this.subJob = subJob;
            this.start = start;
            this.end = end;
            this.multiStream = multiStream;
            this.state = state;
            this.stepCtx = stepCtx;
            this.stepCount = stepCount;
            this.durationText = durationText;
            this.env = env;
            this.execId = execId;
            this.cycleDate = cycleDate;
        }

        String toCsv() {
            return String.join(",", escape(stream),escape(cycleDate), escape(source), 
                    escape(subJob), escape(start), escape(end),
                    escape(durationText),escape(state));
        }

        private String escape(String s) {
            if (s == null) return "";
            if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
                return "\"" + s.replace("\"", "\"\"") + "\"";
            }
            return s;
        }
    }
}

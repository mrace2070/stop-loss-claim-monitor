package com.stoploss.monitor.ingest.parser;

import java.io.IOException;
import java.io.Reader;
import java.util.List;

/**
 * A claims-file parser for one TPA layout. Implementations are plain
 * classes (no Spring annotations) so they stay trivially unit-testable.
 *
 * <p>Dispatch is header-sniffed, not filename-based: the ingest service
 * reads the first non-comment line of the upload and asks each parser
 * whether it {@link #handles(List) handles} that header. The first
 * match wins. An unknown layout is a user-facing 400, not a crash.
 */
public interface ClaimRowParser {

    String name();

    boolean handles(List<String> headerColumns);

    List<ParsedRow> parse(Reader reader) throws IOException;
}

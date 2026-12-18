/**
 * Read models built from the channel event stream (phase 3: per-channel activity). Consumes events
 * through the stream, never by calling into messaging's write path.
 */
@ApplicationModule(allowedDependencies = {"messaging::dto", "shared"})
package com.connect.core.activity;

import org.springframework.modulith.ApplicationModule;

/*---------------------------------------------------------------------------------------------
 *  Copyright (c) Microsoft Corporation. All rights reserved.
 *--------------------------------------------------------------------------------------------*/

package com.github.copilot.sdk.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Filter flags controlling which slash-command sources are included by
 * {@link SessionCommandsApi#list(CommandsListFilters)}.
 * <p>
 * Each flag is a {@link Boolean} so callers can leave it {@code null}
 * to accept the CLI's default (typically: include the source).
 *
 * @param includeBuiltins
 *            whether to include runtime built-in commands
 * @param includeSkills
 *            whether to include enabled user-invocable skills
 * @param includeClientCommands
 *            whether to include commands registered by SDK clients
 * @since 1.0.0
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CommandsListFilters(
        @JsonProperty("includeBuiltins") Boolean includeBuiltins,
        @JsonProperty("includeSkills") Boolean includeSkills,
        @JsonProperty("includeClientCommands") Boolean includeClientCommands) {

    /** Returns filters that accept the CLI's defaults for all sources. */
    public static CommandsListFilters defaults() {
        return new CommandsListFilters(null, null, null);
    }
}

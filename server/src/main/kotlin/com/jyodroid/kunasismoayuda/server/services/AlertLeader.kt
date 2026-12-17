package com.jyodroid.kunasismoayuda.server.services

/**
 * Decides which server process runs the quake alert poll. Two dynos, or Heroku preboot overlapping the
 * old and new dyno during a deploy, must not both send the same alert: only the leader ticks.
 */
fun interface AlertLeader {
    /** True if this process is the leader now (acquiring the lead if it's free). */
    suspend fun isLeader(): Boolean

    companion object {
        /** A single process (DB-less dev mode, tests): always the leader. */
        val ALWAYS = AlertLeader { true }
    }
}

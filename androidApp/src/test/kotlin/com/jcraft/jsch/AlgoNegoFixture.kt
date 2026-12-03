package com.jcraft.jsch

/** Test-only access to the package-private constructor (index 0 = kex, 1 = server_host_key, 2 = cipher.c2s, …). */
fun algoNegoFailureForTest(index: Int, jschProposal: String, serverProposal: String): JSchException =
    JSchAlgoNegoFailException(index, jschProposal, serverProposal)

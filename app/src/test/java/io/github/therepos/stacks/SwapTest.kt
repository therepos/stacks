package io.github.therepos.stacks

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwapTest {
    private val id = "0123456789abcdef0123456789abcdef"
    private fun portainer(network: String = "bridge") = JSONObject(
        """{"Id":"$id","Name":"/portainer","Image":"sha256:old",
        "Config":{"Hostname":"0123456789ab","Image":"portainer/portainer-ce:lts","Entrypoint":["/portainer"],"Cmd":["-H","unix:///var/run/docker.sock"],
          "Env":["PATH=/bin","TZ=Asia/Singapore"],"WorkingDir":"/","Labels":{"from.image":"1","mine":"yes"},"ExposedPorts":{"9443/tcp":{}},"Volumes":{"/data":{}}},
        "HostConfig":{"NetworkMode":"$network","AutoRemove":false,"RestartPolicy":{"Name":"always"},"GroupAdd":["996"],"SecurityOpt":["apparmor=unconfined"],
          "Binds":["/var/run/docker.sock:/var/run/docker.sock","/mnt/sec/apps:/mnt/sec/apps"],"PortBindings":{"9443/tcp":[{"HostPort":"9443"}]}},
        "Mounts":[{"Type":"bind","Source":"/var/run/docker.sock","Destination":"/var/run/docker.sock"},
          {"Type":"bind","Source":"/mnt/sec/apps","Destination":"/mnt/sec/apps"},{"Type":"volume","Name":"abc123","Destination":"/data"}],
        "NetworkSettings":{"Networks":{"$network":{"IPAMConfig":{"IPv4Address":"172.30.0.5"},"Aliases":["pt","0123456789ab"],"Links":null},"extra":{"IPAMConfig":null,"Aliases":null}}}}"""
    )
    private val image = JSONObject("""{"Entrypoint":["/portainer"],"Env":["PATH=/bin"],"WorkingDir":"/","Labels":{"from.image":"1"},"ExposedPorts":{"9443/tcp":{}},"Volumes":{"/data":{}}}""")

    @Test fun imageNames() {
        assertEquals("portainer/portainer-ce" to "lts", Swap.ref("portainer/portainer-ce:lts"))
        assertEquals("portainer/portainer-ce" to "latest", Swap.ref("portainer/portainer-ce"))
        assertEquals("host:5000/p/ce" to "lts", Swap.ref("host:5000/p/ce:lts"))
        assertEquals("host:5000/p/ce" to "latest", Swap.ref("host:5000/p/ce"))
        assertNull(Swap.ref("portainer/portainer-ce@sha256:abc"))
        assertNull(Swap.ref("sha256:abc"))
    }

    @Test fun versionsCompareAsNumbers() {
        assertTrue(Swap.newer("2.45.10", "2.45.9"))
        assertTrue(Swap.newer("2.46", "2.45.9"))
        assertFalse(Swap.newer("2.45.6", "2.45.6"))
        assertFalse(Swap.newer("", "2.45.6"))
        assertFalse(Swap.newer("2.39.9", "2.45.6"))
    }

    @Test fun cloneKeepsSettingsAndDropsWhatTheOldImageBrought() {
        val c = Swap.clone(portainer(), image, "portainer/portainer-ce:lts")
        assertEquals("portainer/portainer-ce:lts", c.getString("Image"))
        listOf("Hostname", "Entrypoint", "WorkingDir").forEach { assertFalse(it, c.has(it)) }
        assertEquals("""["-H","unix:///var/run/docker.sock"]""", c.getJSONArray("Cmd").toString().replace("\\/", "/"))
        assertEquals("""["TZ=Asia/Singapore"]""", c.getJSONArray("Env").toString().replace("\\/", "/"))
        assertEquals(setOf("mine"), c.getJSONObject("Labels").keys().asSequence().toSet())
        val host = c.getJSONObject("HostConfig")
        assertEquals("always", host.getJSONObject("RestartPolicy").getString("Name"))
        assertEquals("9443", host.getJSONObject("PortBindings").getJSONArray("9443/tcp").getJSONObject(0).getString("HostPort"))
        // The unnamed volume that holds the data is named, or the new container would start empty.
        assertEquals("abc123:/data", host.getJSONArray("Binds").getString(2))
        assertEquals(3, host.getJSONArray("Binds").length())
        assertFalse(c.has("NetworkingConfig"))
    }

    @Test fun cloneKeepsNetworks() {
        val c = Swap.clone(portainer("proxy"), image, "x:1")
        val e = c.getJSONObject("NetworkingConfig").getJSONObject("EndpointsConfig").getJSONObject("proxy")
        assertEquals("172.30.0.5", e.getJSONObject("IPAMConfig").getString("IPv4Address"))
        assertEquals("""["pt"]""", e.getJSONArray("Aliases").toString())
        assertEquals(listOf("extra"), Swap.otherNetworks(portainer("proxy")).map { it.first })
        assertEquals(listOf("extra"), Swap.otherNetworks(portainer()).map { it.first })
    }

    @Test fun ownStartCommandKeepsItsArguments() {
        val own = portainer()
        own.getJSONObject("Config").put("Entrypoint", org.json.JSONArray(listOf("/wrap"))).put("Cmd", org.json.JSONArray(listOf("a")))
        val c = Swap.clone(own, JSONObject(image.toString()).put("Cmd", org.json.JSONArray(listOf("a"))), "x:1")
        assertTrue(c.has("Entrypoint") && c.has("Cmd"))
    }

    @Test fun whatCannotBeUpdated() {
        assertNull(Swap.unsupported(portainer()))
        assertNotNull(Swap.unsupported(portainer("container:abc")))
        assertNotNull(Swap.unsupported(portainer().put("Mounts", org.json.JSONArray())))
        val rm = portainer()
        rm.getJSONObject("HostConfig").put("AutoRemove", true)
        assertNotNull(Swap.unsupported(rm))
    }

    @Test fun helperReachesOnlyDockerAndTheData() {
        val h = Swap.helper(portainer(), "new1", "docker:28-cli")
        assertEquals("""["/var/run/docker.sock:/var/run/docker.sock","abc123:/data"]""", h.getJSONObject("HostConfig").getJSONArray("Binds").toString().replace("\\/", "/"))
        assertEquals("""["apparmor=unconfined"]""", h.getJSONObject("HostConfig").getJSONArray("SecurityOpt").toString())
        assertTrue(h.getJSONArray("Env").toString().contains("NAME=portainer"))
    }

    @Test fun readsTheHelper() {
        assertEquals(UpdateState.Phase.DONE, Swap.outcome("stacks:copied\nstacks:done\n").phase)
        val back = Swap.outcome("stacks:copied\nstacks:log:\u001B[31mFTL no\u001B[0m\nstacks:back:It did not answer.\n")
        assertEquals(UpdateState(UpdateState.Phase.BACK, why = "It did not answer.", log = "FTL no"), back)
        assertEquals("No space.", Swap.outcome("stacks:same:No space.\n").why)
        assertEquals(UpdateState.Phase.UNCHANGED, Swap.outcome("").phase)
    }
}

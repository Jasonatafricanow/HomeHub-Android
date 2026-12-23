package com.jason.homehub.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyModelsTest {
    @Test
    fun xfoldExitWheel_wrapsCircularlyInRequestedOrder() {
        assertEquals(XFoldExitOption.SMART, XFoldExitOption.MAPUTO.prev())
        assertEquals(XFoldExitOption.LONDON, XFoldExitOption.MAPUTO.next())
        assertEquals(XFoldExitOption.SEATTLE, XFoldExitOption.LONDON.next())
        assertEquals(XFoldExitOption.SMART, XFoldExitOption.SEATTLE.next())
        assertEquals(XFoldExitOption.MAPUTO, XFoldExitOption.SMART.next())

        assertEquals(XFoldExitOption.MAPUTO, XFoldExitOption.fromMihomoTarget("马普托出口"))
        assertEquals(XFoldExitOption.LONDON, XFoldExitOption.fromMihomoTarget("伦敦出口"))
        assertEquals(XFoldExitOption.SEATTLE, XFoldExitOption.fromMihomoTarget("西雅图出口"))
        assertEquals(XFoldExitOption.SMART, XFoldExitOption.fromMihomoTarget("智能分流"))
        assertNull(XFoldExitOption.fromMihomoTargetOrNull("跟随默认规则"))
        assertEquals(XFoldExitOption.SMART, XFoldExitOption.fromMihomoTarget("跟随默认规则"))
    }

    @Test
    fun snapshotParsing_resolvesNestedLeavesAndPartitionsDevices() {
        val sampleJson = """
            {
              "gateway": {
                "version": "v1.19.1",
                "error": null,
                "mode": "rule",
                "mixedPort": 7890,
                "allowLan": true,
                "tun": { "enable": true, "device": "utun", "stack": "mixed" }
              },
              "proxies": {
                "data": {
                  "groups": [
                    { "name": "XFold5", "type": "Selector", "now": "马普托出口", "all": ["伦敦出口","西雅图出口","马普托出口","跟随默认规则","智能分流"] },
                    { "name": "XFold5-模式", "type": "Selector", "now": "智能分流", "all": ["智能分流","跟随默认规则"] },
                    { "name": "Laptop-A", "type": "Selector", "now": "伦敦出口", "all": ["伦敦出口","西雅图出口","马普托出口","跟随默认规则","智能分流"] },
                    { "name": "设备-MacBook", "type": "Selector", "now": "西雅图出口", "all": ["伦敦出口","西雅图出口","马普托出口","智能分流"] },
                    { "name": "🚀 节点选择", "type": "Selector", "now": "智能", "all": ["伦敦出口","西雅图出口","马普托出口","DIRECT","智能"] },
                    { "name": "马普托出口", "type": "Fallback", "now": "马普托经伦敦-容灾", "all": ["马普托经伦敦-容灾"] },
                    { "name": "马普托经伦敦-容灾", "type": "Fallback", "now": "马普托-CDN-QUIC-边缘A", "all": ["马普托-CDN-QUIC-边缘A"] },
                    { "name": "伦敦出口", "type": "Fallback", "now": "伦敦-CDN-边缘A", "all": ["伦敦-CDN-边缘A"] },
                    { "name": "西雅图出口", "type": "Fallback", "now": "西雅图-经伦敦CDN-边缘A", "all": ["西雅图-经伦敦CDN-边缘A"] },
                    { "name": "智能", "type": "URLTest", "now": "伦敦-CDN-边缘A", "all": ["伦敦-CDN-边缘A","西雅图-经伦敦CDN-边缘A"] }
                  ],
                  "nodes": [
                    { "name": "马普托-CDN-QUIC-边缘A", "type": "Hysteria2", "delay": 459, "alive": true, "udp": true },
                    { "name": "伦敦-CDN-边缘A", "type": "VLESS", "delay": 224, "alive": true, "udp": true },
                    { "name": "西雅图-经伦敦CDN-边缘A", "type": "VLESS", "delay": 512, "alive": true, "udp": true }
                  ]
                }
              },
              "connections": {
                "data": {
                  "total": 18,
                  "uploadTotal": 2097152,
                  "downloadTotal": 52428800,
                  "sources": [
                    { "ip": "192.0.2.11", "count": 9, "up": 10240, "down": 1048576, "chains": [{"chain": "XFold5 → 马普托出口", "count": 9}] }
                  ],
                  "recent": [
                    { "id": "c1", "start": "2026-12-16T15:00:00Z", "source": "192.0.2.11", "host": "google.com", "port": "443", "network": "tcp", "chain": "XFold5 → 马普托出口", "rule": "AND,SrcIP", "up": 1200, "down": 9800 }
                  ]
                }
              },
              "rules": {
                "data": [
                  { "type": "AND", "payload": "SrcIPCIDR,192.0.2.11/32", "proxy": "XFold5" }
                ]
              },
              "fuse": { "group": "🚀 节点选择", "state": null }
            }
        """.trimIndent()

        val snap = ProxyNetworkSnapshot.fromJson(sampleJson)
        assertNotNull(snap)
        snap!!

        assertEquals("rule", snap.gateway.mode)
        assertTrue(snap.gateway.tunEnabled)
        assertEquals("马普托出口", snap.xfoldCurrentTarget())

        val maputoLeaf = snap.resolveLeaf("马普托出口")
        assertEquals("马普托-CDN-QUIC-边缘A", maputoLeaf.leafName)
        assertEquals(459, maputoLeaf.delayMs)

        val smartLeaf = snap.resolveLeaf("智能分流")
        assertEquals("伦敦-CDN-边缘A", smartLeaf.leafName)
        assertEquals(224, smartLeaf.delayMs)

        assertTrue(snap.wheelSubtitleFor(XFoldExitOption.MAPUTO).contains("459ms"))
        assertTrue(snap.wheelCompactLatencyFor(XFoldExitOption.LONDON).contains("224ms"))

        val deviceNames = snap.lanDeviceGroups().map { it.name }
        assertEquals(listOf("Laptop-A", "设备-MacBook"), deviceNames)
        assertFalse(deviceNames.contains("XFold5"))
        assertFalse(deviceNames.contains("XFold5-模式"))

        val coreNames = snap.coreRoutingGroups().map { it.name }
        assertTrue(coreNames.contains("🚀 节点选择"))
        assertTrue(coreNames.contains("马普托出口"))
        assertFalse(coreNames.contains("XFold5"))

        assertEquals("50.0 MB", ProxyNetworkSnapshot.formatBytes(52428800L))
        assertEquals("XFold5 (192.0.2.11)", ProxyNetworkSnapshot.friendlySourceLabel("192.0.2.11"))
        assertEquals("192.0.2.11", snap.deviceIpFor("XFold5"))

        // Primary vs advanced routing split & leaf flattening
        val primaryNames = snap.primaryRoutingGroups().map { it.name }
        assertTrue(primaryNames.contains("🚀 节点选择"))
        assertTrue(primaryNames.contains("马普托出口"))
        assertFalse(primaryNames.contains("马普托经伦敦-容灾"))
        assertTrue(snap.advancedRoutingGroups().map { it.name }.contains("马普托经伦敦-容灾"))
        assertEquals(listOf("马普托-CDN-QUIC-边缘A"), snap.resolveLeafMembers("马普托出口"))
    }

    @Test
    fun deviceGroups_deduplicatesAliasesAndExcludesNonDevicesAndInfraByDefault() {
        val raw = """
            {
              "gateway": { "mode": "rule" },
              "proxies": {
                "data": {
                  "groups": [
                    { "name": "XFold5", "type": "Selector", "now": "智能分流", "all": ["智能分流","马普托出口"] },
                    { "name": "设备-XFold5", "type": "Selector", "now": "智能分流", "all": ["智能分流"] },
                    { "name": "MacBook", "type": "Selector", "now": "伦敦出口", "all": ["伦敦出口"] },
                    { "name": "设备-MacBook", "type": "Selector", "now": "伦敦出口", "all": ["伦敦出口","智能分流"] },
                    { "name": "设备-WiFi中继", "type": "Selector", "now": "智能分流", "all": ["智能分流"] },
                    { "name": "指定服务代理", "type": "Selector", "now": "智能分流", "all": ["智能分流","跟随默认规则"] },
                    { "name": "Laptop-A-模式", "type": "Selector", "now": "智能分流", "all": ["智能分流"] }
                  ],
                  "nodes": []
                }
              },
              "connections": { "data": {} },
              "rules": { "data": [] },
              "fuse": {}
            }
        """.trimIndent()
        val snap = ProxyNetworkSnapshot.fromJson(raw)!!
        val personal = snap.allDeviceGroups(includeInfra = false).map { it.name }
        assertEquals(listOf("XFold5", "设备-MacBook"), personal)
        val withInfra = snap.allDeviceGroups(includeInfra = true).map { it.name }
        assertTrue(withInfra.contains("设备-WiFi中继"))
    }
}

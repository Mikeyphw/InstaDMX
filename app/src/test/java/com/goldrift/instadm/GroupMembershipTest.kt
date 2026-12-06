package com.goldrift.instadm

import com.goldrift.instadm.data.RealtimeEvent
import com.goldrift.instadm.data.db.ParticipantEntity
import com.goldrift.instadm.data.db.ThreadEntity
import com.goldrift.instadm.data.db.ThreadWithParticipants
import com.goldrift.instadm.data.encodeAdminUserIds
import com.goldrift.instadm.data.parseAdminUserIds
import com.goldrift.instadm.ui.chat.Conversation
import com.goldrift.instadm.ui.chat.ConversationParticipant
import com.goldrift.instadm.ui.chat.Contact
import com.goldrift.instadm.ui.chat.adminIgIds
import com.goldrift.instadm.ui.chat.canChangeAdminRole
import com.goldrift.instadm.ui.chat.canManageMembership
import com.goldrift.instadm.ui.chat.canRemoveMember
import com.goldrift.instadm.ui.chat.groupTitleWasRejected
import com.goldrift.instadm.ui.chat.isAlreadyGroupMember
import com.goldrift.instadm.ui.chat.isGroupRecipientCountValid
import com.goldrift.instadm.ui.chat.toConversation
import com.goldrift.instadm.ui.chat.withAddedParticipants
import com.goldrift.instadm.ui.chat.withParticipantAdmin
import com.goldrift.instadm.ui.chat.withTitle
import com.goldrift.instadm.ui.chat.withoutParticipant
import com.goldrift.instadm.ui.search.SearchUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupMembershipTest {
    @Test
    fun canRemoveMemberRequiresGroupAndAdminPermissions() {
        val member = ConversationParticipant(
            fbid = 200L,
            name = "Dev Patel",
            initials = "DP",
            igId = "ig-dev",
            username = "dev.patel",
        )
        val noIgId = member.copy(igId = "")

        assertTrue(canRemoveMember(isGroup = true, viewerIsAdmin = true, target = member))
        assertFalse(canRemoveMember(isGroup = true, viewerIsAdmin = false, target = member))
        assertFalse(canRemoveMember(isGroup = false, viewerIsAdmin = true, target = member))
        assertFalse(canRemoveMember(isGroup = true, viewerIsAdmin = true, target = noIgId))
    }

    @Test
    fun canManageMembershipOnlyAppliesToNonDraftGroups() {
        val group = Conversation(
            id = "g1",
            contact = Contact("g1", "Design crew", "DC"),
            isGroup = true,
        )
        val dm = group.copy(isGroup = false)
        val draftGroup = group.copy(draftRecipientFbid = "123")

        assertTrue(group.canManageMembership())
        assertFalse(dm.canManageMembership())
        assertFalse(draftGroup.canManageMembership())
    }

    @Test
    fun isAlreadyGroupMemberMatchesByIgIdOrFbid() {
        val existing = listOf(
            ConversationParticipant(fbid = 201L, name = "Maya", initials = "M", igId = "ig-maya"),
            ConversationParticipant(fbid = 202L, name = "Dev", initials = "D", igId = "ig-dev"),
        )
        assertTrue(
            isAlreadyGroupMember(
                candidate = SearchUser(fbid = "999", igId = "ig-maya", username = "maya", name = "Maya"),
                participants = existing,
                viewerFbid = 100L,
                viewerIgId = "ig-viewer",
            ),
        )
        assertTrue(
            isAlreadyGroupMember(
                candidate = SearchUser(fbid = "202", igId = "", username = "dev", name = "Dev"),
                participants = existing,
                viewerFbid = 100L,
                viewerIgId = "ig-viewer",
            ),
        )
        assertTrue(
            isAlreadyGroupMember(
                candidate = SearchUser(fbid = "100", igId = "ig-viewer", username = "me", name = "Alex"),
                participants = existing,
                viewerFbid = 100L,
                viewerIgId = "ig-viewer",
            ),
        )
        assertFalse(
            isAlreadyGroupMember(
                candidate = SearchUser(fbid = "303", igId = "ig-jo", username = "jo", name = "Jo"),
                participants = existing,
                viewerFbid = 100L,
                viewerIgId = "ig-viewer",
            ),
        )
    }

    @Test
    fun adminUserIdsRoundTripAndDeduplicate() {
        val encoded = encodeAdminUserIds(listOf(" ig-1 ", "", "ig-2", "ig-1"))
        assertEquals(listOf("ig-1", "ig-2"), parseAdminUserIds(encoded))
        assertEquals(emptyList<String>(), parseAdminUserIds(""))
        assertEquals(emptyList<String>(), parseAdminUserIds("not-json"))
    }

    @Test
    fun protocolMapperMapsViewerAndParticipantAdminFlags() {
        val row = ThreadWithParticipants(
            thread = ThreadEntity(
                id = "group-1",
                isGroup = true,
                title = "Design crew",
                adminUserIds = """["ig-viewer","ig-maya"]""",
                viewerIsAdmin = true,
            ),
            participants = listOf(
                ParticipantEntity(
                    threadId = "group-1",
                    igUserId = "ig-viewer",
                    fbid = 111L,
                    username = "alex",
                    name = "Alex Rivera",
                    isViewer = true,
                ),
                ParticipantEntity(
                    threadId = "group-1",
                    igUserId = "ig-maya",
                    fbid = 222L,
                    username = "maya",
                    name = "Maya Chen",
                    isViewer = false,
                ),
                ParticipantEntity(
                    threadId = "group-1",
                    igUserId = "ig-dev",
                    fbid = 333L,
                    username = "dev",
                    name = "Dev Patel",
                    isViewer = false,
                ),
            ),
        )

        val conversation = row.toConversation(previous = null)
        assertTrue(conversation.viewerIsAdmin)
        assertEquals(2, conversation.participants.size)
        assertTrue(conversation.participants.first { it.igId == "ig-maya" }.isAdmin)
        assertFalse(conversation.participants.first { it.igId == "ig-dev" }.isAdmin)
    }

    @Test
    fun realtimeEventParsesMembershipAndAdminChanges() {
        val join = RealtimeEvent.fromJson(
            """
            {
              "type": "member.join",
              "thread_id": "g1",
              "thread_title": "Design crew",
              "participants": [
                {"ig_id": "ig-jo", "fbid": 444, "username": "jo.w", "name": "Jo Whitfield", "is_viewer": false}
              ],
              "message": {
                "id": "mid.join",
                "sender_fbid": 222,
                "is_from_viewer": false,
                "timestamp_ms": 1700000001000,
                "kind": "admin",
                "text": "Maya added Jo Whitfield."
              }
            }
            """.trimIndent(),
        )
        assertNotNull(join)
        assertEquals("member.join", join!!.type)
        assertEquals("Design crew", join.threadTitle)
        assertEquals(1, join.participants.size)
        assertEquals("ig-jo", join.participants[0].igId)
        assertEquals(444L, join.participants[0].fbid)
        assertEquals("mid.join", join.message?.id)

        val leave = RealtimeEvent.fromJson(
            """
            {
              "type": "member.leave",
              "thread_id": "g1",
              "participant_fbid": 333,
              "from_viewer": false
            }
            """.trimIndent(),
        )
        assertNotNull(leave)
        assertEquals("member.leave", leave!!.type)
        assertEquals(333L, leave.participantFbid)
        assertFalse(leave.fromViewer)

        val admin = RealtimeEvent.fromJson(
            """
            {
              "type": "admin.change",
              "thread_id": "g1",
              "admin_user_ids": ["ig-viewer", "ig-maya"]
            }
            """.trimIndent(),
        )
        assertNotNull(admin)
        assertEquals("admin.change", admin!!.type)
        assertEquals(listOf("ig-viewer", "ig-maya"), admin.adminUserIds)
    }

    @Test
    fun conversationMembershipHelpersApplyRemovalAndAdditionImmediately() {
        val maya = ConversationParticipant(fbid = 201L, name = "Maya", initials = "M", igId = "ig-maya", isAdmin = true)
        val dev = ConversationParticipant(fbid = 202L, name = "Dev", initials = "D", igId = "ig-dev")
        val jo = ConversationParticipant(fbid = 303L, name = "Jo", initials = "J", igId = "ig-jo")
        val group = Conversation(
            id = "g1",
            contact = Contact("g1", "Design crew", "DC"),
            isGroup = true,
            participants = listOf(maya, dev),
            viewerIsAdmin = true,
        )

        val afterRemove = group.withoutParticipant(userIgId = "ig-dev", userFbid = 202L)
        assertEquals(listOf(maya), afterRemove.participants)

        val afterAdd = afterRemove.withAddedParticipants(listOf(jo), title = "Design + Jo")
        assertEquals(listOf(maya, jo), afterAdd.participants)
        assertEquals("Design + Jo", afterAdd.contact.name)
    }

    @Test
    fun groupCreationNeedsTwoToTwoHundredFiftyRecipients() {
        assertFalse(isGroupRecipientCountValid(0))
        assertFalse(isGroupRecipientCountValid(1))
        assertTrue(isGroupRecipientCountValid(2))
        assertTrue(isGroupRecipientCountValid(250))
        assertFalse(isGroupRecipientCountValid(251))
    }

    @Test
    fun onlyAnAdminViewerOfAGroupCanChangeAnotherMembersRole() {
        val member = ConversationParticipant(
            fbid = 201L,
            name = "Maya",
            initials = "M",
            igId = "ig-maya",
        )
        val admin = member.copy(isAdmin = true)
        val noIgId = member.copy(igId = "")

        assertTrue(canChangeAdminRole(isGroup = true, viewerIsAdmin = true, target = member))
        assertTrue(canChangeAdminRole(isGroup = true, viewerIsAdmin = true, target = admin))
        assertFalse(canChangeAdminRole(isGroup = true, viewerIsAdmin = false, target = member))
        assertFalse(canChangeAdminRole(isGroup = false, viewerIsAdmin = true, target = member))
        assertFalse(canChangeAdminRole(isGroup = true, viewerIsAdmin = true, target = noIgId))
    }

    @Test
    fun conversationHelpersApplyRenamesAndAdminRoleChangesImmediately() {
        val maya = ConversationParticipant(
            fbid = 201L,
            name = "Maya",
            initials = "M",
            igId = "ig-maya",
        )
        val group = Conversation(
            id = "g1",
            contact = Contact("g1", "Design crew", "DC"),
            isGroup = true,
            participants = listOf(maya),
            viewerIsAdmin = true,
        )

        val renamed = group.withTitle("Design guild")
        assertEquals("Design guild", renamed.contact.name)
        assertEquals("DG", renamed.contact.initials)

        val promoted = renamed.withParticipantAdmin("ig-maya", isAdmin = true)
        assertTrue(promoted.participants.single().isAdmin)
        assertEquals(listOf("ig-maya", "ig-viewer"), promoted.adminIgIds("ig-viewer"))
        val demoted = promoted.withParticipantAdmin("ig-maya", isAdmin = false)
        assertFalse(demoted.participants.single().isAdmin)
        assertEquals(listOf("ig-viewer"), demoted.adminIgIds("ig-viewer"))
    }

    @Test
    fun groupTitleFailureIsOnlyReportedWhenInstagramRejectedARequestedName() {
        assertTrue(groupTitleWasRejected("Design crew", titleApplied = false, titleError = ""))
        assertTrue(
            groupTitleWasRejected(
                "Design crew",
                titleApplied = true,
                titleError = "Title not allowed",
            ),
        )
        assertFalse(groupTitleWasRejected("Design crew", titleApplied = true, titleError = ""))
        assertFalse(groupTitleWasRejected("", titleApplied = false, titleError = ""))
        assertFalse(groupTitleWasRejected("Design crew", titleApplied = null, titleError = ""))
    }

    @Test
    fun realtimeEventParsesThreadNameAndImageChanges() {
        val renamed = RealtimeEvent.fromJson(
            """
            {
              "type": "thread.name",
              "thread_id": "7001",
              "seq_id": 103,
              "raw_type": "SlideUQPPThreadName",
              "timestamp_ms": 1700000003000,
              "thread_title": "Design crew"
            }
            """.trimIndent(),
        )
        assertNotNull(renamed)
        assertEquals("thread.name", renamed!!.type)
        assertEquals("7001", renamed.threadId)
        assertEquals("Design crew", renamed.threadTitle)

        val image = RealtimeEvent.fromJson(
            """
            {
              "type": "thread.image",
              "thread_id": "7001",
              "seq_id": 104,
              "raw_type": "SlideUQPPThreadImage",
              "timestamp_ms": 1700000003000,
              "thread_image_url": "https://cdn.example.invalid/group.jpg"
            }
            """.trimIndent(),
        )
        assertNotNull(image)
        assertEquals("thread.image", image!!.type)
        assertEquals("https://cdn.example.invalid/group.jpg", image.threadImageUrl)

        val removed = RealtimeEvent.fromJson(
            """
            {
              "type": "thread.image",
              "thread_id": "7001",
              "seq_id": 105,
              "raw_type": "SlideUQPPThreadImage"
            }
            """.trimIndent(),
        )
        assertNotNull(removed)
        assertEquals("", removed!!.threadImageUrl)
    }
}

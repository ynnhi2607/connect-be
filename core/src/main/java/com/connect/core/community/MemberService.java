package com.connect.core.community;

import com.connect.core.community.dto.AccessRevoked;
import com.connect.core.community.dto.MemberView;
import com.connect.core.community.exception.CommunityException;
import com.connect.core.community.model.ServerMember;
import com.connect.core.community.model.ServerMemberId;
import com.connect.core.community.repository.ServerMemberRepository;
import com.connect.core.identity.AccountService;
import com.connect.core.identity.dto.UserSummary;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MemberService {

    private static final String UNKNOWN_USER = "Deleted user";

    private final ServerMemberRepository members;
    private final ServerAccess access;
    private final AccountService accounts;
    private final ApplicationEventPublisher events;

    public MemberService(ServerMemberRepository members, ServerAccess access, AccountService accounts,
            ApplicationEventPublisher events) {
        this.members = members;
        this.access = access;
        this.accounts = accounts;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<MemberView> list(UUID actorId, UUID serverId) {
        access.requireMember(serverId, actorId);
        List<ServerMember> all = members.findByIdServerIdOrderByJoinedAtAscIdUserIdAsc(serverId);
        Map<UUID, UserSummary> users = accounts.summaries(all.stream().map(ServerMember::getUserId).toList());
        return all.stream().map(member -> view(member, users)).toList();
    }

    /** Owners promote members to moderator or demote them; ownership transfer is a separate feature. */
    @Transactional
    public MemberView changeRole(UUID actorId, UUID serverId, UUID targetUserId, ServerRole newRole) {
        access.requireOwner(serverId, actorId);
        if (newRole == ServerRole.OWNER) {
            throw CommunityException.cannotChangeOwnerRole();
        }
        ServerMember target = members.findById(new ServerMemberId(serverId, targetUserId))
                .orElseThrow(CommunityException::memberNotFound);
        if (target.getRole() == ServerRole.OWNER) {
            throw CommunityException.cannotChangeOwnerRole();
        }
        target.changeRole(newRole);
        return view(target, accounts.summaries(List.of(targetUserId)));
    }

    /** Moderators remove members; owners remove anyone else. Nobody removes an equal or higher role. */
    @Transactional
    public void remove(UUID actorId, UUID serverId, UUID targetUserId) {
        if (actorId.equals(targetUserId)) {
            throw CommunityException.cannotRemoveSelf();
        }
        ServerMember actor = access.requireModerator(serverId, actorId);
        ServerMember target = members.findById(new ServerMemberId(serverId, targetUserId))
                .orElseThrow(CommunityException::memberNotFound);
        if (!actor.getRole().outranks(target.getRole())) {
            throw CommunityException.insufficientRole();
        }
        members.delete(target);
        events.publishEvent(new AccessRevoked.MemberRemoved(serverId, targetUserId));
    }

    private static MemberView view(ServerMember member, Map<UUID, UserSummary> users) {
        UserSummary user = users.get(member.getUserId());
        return new MemberView(member.getUserId(), user == null ? UNKNOWN_USER : user.displayName(), member.getRole(),
                member.getJoinedAt());
    }
}

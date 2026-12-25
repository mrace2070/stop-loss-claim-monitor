package com.stoploss.monitor.group;

import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.stoploss.monitor.security.AppUserPrincipal;
import com.stoploss.monitor.user.UserRole;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class EmployerGroupController {

    private final EmployerGroupRepository groupRepo;

    @GetMapping("/groups")
    public List<GroupView> listGroups(@AuthenticationPrincipal AppUserPrincipal principal) {
        List<EmployerGroup> all = groupRepo.findAllByOrderByExternalIdAsc();
        List<EmployerGroup> visible = (principal.role() == UserRole.ANALYST)
                ? all
                : all.stream().filter(g -> principal.groupIds().contains(g.getId())).toList();
        return visible.stream()
                .map(g -> new GroupView(g.getId(), g.getExternalId(), g.getName()))
                .toList();
    }

    public record GroupView(Long id, String externalId, String name) {}
}

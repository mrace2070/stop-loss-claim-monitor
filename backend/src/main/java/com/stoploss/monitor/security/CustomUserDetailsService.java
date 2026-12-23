package com.stoploss.monitor.security;

import java.util.HashSet;

import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import com.stoploss.monitor.user.AppUser;
import com.stoploss.monitor.user.AppUserRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements UserDetailsService {

    private final AppUserRepository users;

    @Override
    public AppUserPrincipal loadUserByUsername(String email) throws UsernameNotFoundException {
        AppUser u = users.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("No such user"));
        return AppUserPrincipal.from(u, new HashSet<>(users.findAccessibleGroupIds(u.getId())));
    }
}

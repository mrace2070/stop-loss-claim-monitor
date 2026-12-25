package com.stoploss.monitor.user;

import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.stoploss.monitor.security.AppUserPrincipal;
import com.stoploss.monitor.security.JwtService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AuthController {

    private final AuthenticationManager authManager;
    private final JwtService jwtService;

    @PostMapping("/auth/login")
    public LoginResponse login(@RequestBody @Valid LoginRequest req) {
        try {
            Authentication a = authManager.authenticate(
                    new UsernamePasswordAuthenticationToken(req.email(), req.password()));
            AppUserPrincipal p = (AppUserPrincipal) a.getPrincipal();
            return new LoginResponse(jwtService.create(p), p.email(), p.role().name());
        } catch (AuthenticationException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }
    }

    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal AppUserPrincipal p) {
        return new MeResponse(p.email(), p.role().name(), p.groupIds());
    }

    public record LoginRequest(@Email @NotBlank String email, @NotBlank String password) {}
    public record LoginResponse(String token, String email, String role) {}
    public record MeResponse(String email, String role, Set<Long> groups) {}
}

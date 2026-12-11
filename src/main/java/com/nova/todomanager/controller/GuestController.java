package com.nova.todomanager.controller;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.service.AuthService;
import com.nova.todomanager.service.GuestClaimService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Guest-mode hand-off. The endpoint itself requires a login: it is
 * called right after a successful login to move the browser's guest
 * tasks/notes/tags into the user's account.
 */
@RestController
@RequestMapping("/api/guest")
public class GuestController {

    private final AuthService authService;
    private final GuestClaimService guestClaimService;

    public GuestController(AuthService authService, GuestClaimService guestClaimService) {
        this.authService = authService;
        this.guestClaimService = guestClaimService;
    }

    @PostMapping("/claim")
    public Dtos.GuestClaimResponse claim(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.GuestClaimRequest request) {
        AppUser user = authService.requireUser(auth);
        return guestClaimService.claim(user, request);
    }
}

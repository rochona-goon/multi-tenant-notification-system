package io.github.rochona.notificationsystem.preference.controller;

import io.github.rochona.notificationsystem.preference.dto.PreferenceRequestDto;
import io.github.rochona.notificationsystem.preference.dto.PreferenceResponseDto;
import io.github.rochona.notificationsystem.preference.service.PreferenceService;
import io.github.rochona.notificationsystem.tenant.model.Tenant;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/preferences")
@RequiredArgsConstructor
public class PreferenceController {

    private final PreferenceService preferenceService;


    @PutMapping("/{userId}")
    public ResponseEntity<PreferenceResponseDto> upsertPreference(@PathVariable @NotBlank @Size(max = 100) String userId, @Valid @RequestBody PreferenceRequestDto request, @AuthenticationPrincipal Tenant tenant){
        return ResponseEntity.ok(preferenceService.upsertPreference(tenant, userId, request));
    }

    @GetMapping("/{userId}")
    public ResponseEntity<PreferenceResponseDto> getPreference(@PathVariable @NotBlank @Size(max = 100) String userId, @AuthenticationPrincipal Tenant tenant){
        return ResponseEntity.ok(preferenceService.getPreference(tenant.getId(), userId));
    }

    @GetMapping
    public ResponseEntity<Page<PreferenceResponseDto>> getAllPreferences(@AuthenticationPrincipal Tenant tenant,
                                                                         @RequestParam(defaultValue = "0") int page,
                                                                         @RequestParam(defaultValue = "20") int size,
                                                                         @RequestParam(required = false) String userId){

        if(page < 0){
            throw new IllegalArgumentException("Page number cannot be negative");
        }

        if(size < 1 || size > 100){
            throw new IllegalArgumentException("Page size must be between 1 to 100");
        }

        Pageable pageable = PageRequest.of(page, size, Sort.by("createdAt").descending());


        return ResponseEntity.ok(preferenceService.getAllPreferences(tenant.getId(), userId, pageable));
    }

    @DeleteMapping("/{userId}")
    public ResponseEntity<Void> deletePreference(@PathVariable @NotBlank @Size(max = 100) String userId, @AuthenticationPrincipal Tenant tenant){
        preferenceService.deletePreference(tenant.getId(), userId);
        return ResponseEntity.noContent().build();
    }

}

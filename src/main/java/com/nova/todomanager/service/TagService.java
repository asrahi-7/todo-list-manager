package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;

import java.util.List;

/** Coloured labels for tasks, always scoped to the logged-in owner. */
public interface TagService {

    List<Dtos.TagResponse> list(AppUser owner);

    Dtos.TagResponse create(AppUser owner, Dtos.TagRequest request);

    Dtos.TagResponse update(AppUser owner, Long id, Dtos.TagRequest request);

    /** Deletes the tag and removes it from every task that used it. */
    void delete(AppUser owner, Long id);
}

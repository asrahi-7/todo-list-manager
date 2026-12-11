package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;

/** One search box for everything: tasks and notes together. */
public interface SearchService {

    Dtos.SearchResponse search(AppUser owner, String query);
}

package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.exception.NotFoundException;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Tag;
import com.nova.todomanager.repository.TagRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class TagServiceImpl implements TagService {

    private final TagRepository tagRepository;
    private final ActivityService activityService;

    public TagServiceImpl(TagRepository tagRepository, ActivityService activityService) {
        this.tagRepository = tagRepository;
        this.activityService = activityService;
    }

    @Override
    public List<Dtos.TagResponse> list(AppUser owner) {
        return tagRepository.findByOwnerIdOrderByNameAsc(owner.getId()).stream()
                .map(t -> Dtos.TagResponse.from(t, tagRepository.countTasksWithTag(t.getId())))
                .toList();
    }

    @Override
    @Transactional
    public Dtos.TagResponse create(AppUser owner, Dtos.TagRequest request) {
        String name = request.name().trim();
        if (tagRepository.existsByOwnerIdAndNameIgnoreCase(owner.getId(), name)) {
            throw new ApiException(HttpStatus.CONFLICT, "You already have a tag named '" + name + "'");
        }
        Tag saved = tagRepository.save(new Tag(name, request.color(), owner));
        activityService.log(owner, ActivityAction.TAG_CREATED, "Created tag '" + saved.getName() + "'");
        return Dtos.TagResponse.from(saved, 0);
    }

    @Override
    @Transactional
    public Dtos.TagResponse update(AppUser owner, Long id, Dtos.TagRequest request) {
        Tag tag = findOwned(owner, id);
        String name = request.name().trim();
        if (!tag.getName().equalsIgnoreCase(name)
                && tagRepository.existsByOwnerIdAndNameIgnoreCase(owner.getId(), name)) {
            throw new ApiException(HttpStatus.CONFLICT, "You already have a tag named '" + name + "'");
        }
        tag.setName(name);
        tag.setColor(request.color());
        Tag saved = tagRepository.save(tag);
        return Dtos.TagResponse.from(saved, tagRepository.countTasksWithTag(saved.getId()));
    }

    @Override
    @Transactional
    public void delete(AppUser owner, Long id) {
        Tag tag = findOwned(owner, id);
        String name = tag.getName();
        tagRepository.unlinkFromAllTasks(id);
        tagRepository.delete(tag);
        activityService.log(owner, ActivityAction.TAG_DELETED, "Deleted tag '" + name + "'");
    }

    private Tag findOwned(AppUser owner, Long id) {
        return tagRepository.findByIdAndOwnerId(id, owner.getId())
                .orElseThrow(() -> new NotFoundException("Tag not found"));
    }
}

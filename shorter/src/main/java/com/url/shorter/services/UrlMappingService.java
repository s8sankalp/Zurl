package com.url.shorter.services;

import com.url.shorter.dtos.ClickEventDTO;
import com.url.shorter.dtos.UrlMappingDTO;
import com.url.shorter.models.ClickEvent;
import com.url.shorter.models.UrlMapping;
import com.url.shorter.models.User;
import com.url.shorter.repository.ClickEventRepository;
import com.url.shorter.repository.UrlMappingRepository;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;


@Service
@AllArgsConstructor
public class UrlMappingService {
    private static final String BASE62_CHARACTERS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final long OFFSET =  916132832L;

    private ClickEventRepository clickEventRepository;
    private UrlMappingRepository urlMappingRepository;

    @Transactional
    public UrlMappingDTO createShortUrl(String originalUrl, User user) {
        UrlMapping urlMapping = new UrlMapping();
        urlMapping.setOriginalUrl(originalUrl);
        urlMapping.setUser(user);
        urlMapping.setCreatedDate(LocalDateTime.now());
        UrlMapping savedUrlMapping = urlMappingRepository.save(urlMapping);

        String shortUrl = encodeBase62(savedUrlMapping.getId() + OFFSET);
        savedUrlMapping.setShortUrl(shortUrl);
        savedUrlMapping = urlMappingRepository.save(savedUrlMapping);

        return convertToDto(savedUrlMapping);
    }

    private UrlMappingDTO convertToDto(UrlMapping urlMapping) {
        UrlMappingDTO urlMappingDTO = new UrlMappingDTO();
        urlMappingDTO.setId(urlMapping.getId());
        urlMappingDTO.setOriginalUrl(urlMapping.getOriginalUrl());
        urlMappingDTO.setShortUrl(urlMapping.getShortUrl());
        urlMappingDTO.setClickCount(urlMapping.getClickCount());
        urlMappingDTO.setCreatedDate(urlMapping.getCreatedDate());
        urlMappingDTO.setUsername(urlMapping.getUser().getUsername());
        return urlMappingDTO;
    }

    public String encodeBase62(Long id) {
        if (id == null || id <= 0) {
            return "0";
        }
        long num = id;
        StringBuilder shortUrl = new StringBuilder();
        while (num > 0) {
            int remainder = (int) (num % 62);
            shortUrl.append(BASE62_CHARACTERS.charAt(remainder));
            num /= 62;
        }
        return shortUrl.reverse().toString();
    }

    public Long decodeBase62(String shortUrl) {
        if (shortUrl == null || shortUrl.isEmpty()) {
            return 0L;
        }
        long id = 0;
        for (int i = 0; i < shortUrl.length(); i++) {
            int index = BASE62_CHARACTERS.indexOf(shortUrl.charAt(i));
            if (index == -1) {
                throw new IllegalArgumentException("Invalid Base62 character: " + shortUrl.charAt(i));
            }
            id = id * 62 + index;
        }
        return id;
    }

    public String generateShortUrl(Long id) {
        return encodeBase62(id != null ? id + OFFSET : OFFSET);
    }

    public String generateShortUrl() {
        return encodeBase62(1L + OFFSET);
    }

    public UrlMapping findUrlMappingByShortUrl(String shortUrl) {
        UrlMapping urlMapping = urlMappingRepository.findByShortUrl(shortUrl);
        if (urlMapping == null) {
            try {
                Long decoded = decodeBase62(shortUrl);
                if (decoded != null && decoded > 0) {
                    Long id = decoded > OFFSET ? decoded - OFFSET : decoded;
                    UrlMapping byId = urlMappingRepository.findById(id).orElse(null);
                    if (byId != null && (byId.getShortUrl() == null || byId.getShortUrl().equals(shortUrl))) {
                        urlMapping = byId;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return urlMapping;
    }

    public List<UrlMappingDTO> getUrlsByUser(User user) {
        return urlMappingRepository.findByUser(user).stream()
                .map(this::convertToDto)
                .toList();
    }

    public UrlMappingDTO getMappingByShortUrlAndUser(String shorturl, User user) {
        UrlMapping mapping = findUrlMappingByShortUrl(shorturl);
        if (mapping != null && mapping.getUser().getId().equals(user.getId())) {
            return convertToDto(mapping);
        }
        return null;
    }

    public void deleteUrl(Long urlId, User user) {
        UrlMapping mapping = urlMappingRepository.findById(urlId)
                .orElseThrow(() -> new RuntimeException("URL not found"));
        // Ensure that the user deleting the URL actually owns it
        if (!mapping.getUser().getId().equals(user.getId())) {
            throw new RuntimeException("Unauthorized to delete this URL");
        }
        urlMappingRepository.delete(mapping);
    }

    public List<ClickEventDTO> getClickEventsByDate(String shortUrl, LocalDateTime start, LocalDateTime end) {
        UrlMapping urlMapping = findUrlMappingByShortUrl(shortUrl);
        if (urlMapping != null) {
            return clickEventRepository.findByUrlMappingAndClickDateBetween(urlMapping, start, end).stream()
                    .collect(Collectors.groupingBy(click -> click.getClickDate().toLocalDate(), Collectors.counting()))
                    .entrySet().stream()
                    .map(entry -> {
                        ClickEventDTO clickEventDTO = new ClickEventDTO();
                        clickEventDTO.setClickDate(entry.getKey());
                        clickEventDTO.setCount(entry.getValue());
                        return clickEventDTO;
                    })
                    .collect(Collectors.toList());
        }
        return null;
    }

    public Map<LocalDate, Long> getTotalClicksByUserAndDate(User user, LocalDate start, LocalDate end) {
        List<UrlMapping> urlMappings = urlMappingRepository.findByUser(user);
        List<ClickEvent> clickEvents = clickEventRepository.findByUrlMappingInAndClickDateBetween(urlMappings, start.atStartOfDay(), end.plusDays(1).atStartOfDay());
        return clickEvents.stream()
                .collect(Collectors.groupingBy(click -> click.getClickDate().toLocalDate(), Collectors.counting()));
    }

    public UrlMapping getOriginalUrl(String shortUrl) {
        UrlMapping urlMapping = findUrlMappingByShortUrl(shortUrl);
        if (urlMapping != null) {
            urlMapping.setClickCount(urlMapping.getClickCount() + 1);
            urlMappingRepository.save(urlMapping);
            ClickEvent clickEvent = new ClickEvent();
            clickEvent.setClickDate(LocalDateTime.now());
            clickEvent.setUrlMapping(urlMapping);
            clickEventRepository.save(clickEvent);
        }
        return urlMapping;
    }
}

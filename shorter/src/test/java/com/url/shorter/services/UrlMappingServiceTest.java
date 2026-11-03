package com.url.shorter.services;

import com.url.shorter.dtos.UrlMappingDTO;
import com.url.shorter.models.UrlMapping;
import com.url.shorter.models.User;
import com.url.shorter.repository.ClickEventRepository;
import com.url.shorter.repository.UrlMappingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UrlMappingServiceTest {

    @Mock
    private UrlMappingRepository urlMappingRepository;

    @Mock
    private ClickEventRepository clickEventRepository;

    @InjectMocks
    private UrlMappingService urlMappingService;

    private User testUser;

    @BeforeEach
    void setUp() {
        testUser = new User();
        testUser.setId(1L);
        testUser.setUsername("testuser");
    }

    @Test
    void testEncodeBase62KnownValues() {
        assertEquals("0", urlMappingService.encodeBase62(0L));
        assertEquals("1", urlMappingService.encodeBase62(1L));
        assertEquals("9", urlMappingService.encodeBase62(9L));
        assertEquals("a", urlMappingService.encodeBase62(10L));
        assertEquals("z", urlMappingService.encodeBase62(35L));
        assertEquals("A", urlMappingService.encodeBase62(36L));
        assertEquals("Z", urlMappingService.encodeBase62(61L));
        assertEquals("10", urlMappingService.encodeBase62(62L));
        assertEquals("21", urlMappingService.encodeBase62(125L));
    }

    @Test
    void testDecodeBase62KnownValues() {
        assertEquals(0L, urlMappingService.decodeBase62("0"));
        assertEquals(1L, urlMappingService.decodeBase62("1"));
        assertEquals(10L, urlMappingService.decodeBase62("a"));
        assertEquals(61L, urlMappingService.decodeBase62("Z"));
        assertEquals(62L, urlMappingService.decodeBase62("10"));
        assertEquals(125L, urlMappingService.decodeBase62("21"));
    }

    @Test
    void testEncodeDecodeRoundTrip() {
        long[] testIds = { 1L, 2L, 42L, 125L, 1000L, 999999L, 10000000000L };
        for (long id : testIds) {
            String encoded = urlMappingService.encodeBase62(id);
            long decoded = urlMappingService.decodeBase62(encoded);
            assertEquals(id, decoded, "Failed round-trip for id: " + id);
        }
    }

    @Test
    void testCreateShortUrlUsesBase62OfIdWithOffset() {
        when(urlMappingRepository.save(any(UrlMapping.class))).thenAnswer(invocation -> {
            UrlMapping mapping = invocation.getArgument(0);
            if (mapping.getId() == null) {
                mapping.setId(125L);
            }
            return mapping;
        });

        UrlMappingDTO result = urlMappingService.createShortUrl("https://example.com/very/long/url", testUser);

        assertNotNull(result);
        assertEquals(125L, result.getId());
        assertEquals("1000021", result.getShortUrl());
        assertEquals("https://example.com/very/long/url", result.getOriginalUrl());
        assertEquals("testuser", result.getUsername());

        verify(urlMappingRepository, times(2)).save(any(UrlMapping.class));
    }
}

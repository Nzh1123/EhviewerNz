/*
 * Copyright 2015 Hippo Seven
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

//
// Created by Hippo on 12/27/2015.
//

#include "image_utils.h"

#include <errno.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#ifndef _WIN32
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>
#endif

#define LITTLE_ENDIAN  0x00
#define BIG_ENDIAN 0x01

static unsigned int endian = ~0U;

static unsigned int get_endian() {
  unsigned int x = 1;

  if (endian == ~0U) {
    if (1 == ((char *)&x)[0]) {
      endian = LITTLE_ENDIAN;
    } else {
      endian = BIG_ENDIAN;
    }
  }

  return endian;
}

static int convert_color(int origin) {
  int result;
  unsigned char* orPtr = (unsigned char *) &origin;
  unsigned char* rePtr = (unsigned char *) &result;

  if (get_endian() == BIG_ENDIAN) {
    rePtr[0] = orPtr[1];
    rePtr[1] = orPtr[2];
    rePtr[2] = orPtr[3];
    rePtr[3] = orPtr[0];
  } else {
    rePtr[0] = orPtr[2];
    rePtr[1] = orPtr[1];
    rePtr[2] = orPtr[0];
    rePtr[3] = orPtr[3];
  }

  return result;
}

static void memset_int(int* dst, int val, size_t size) {
  int* maxPtr = dst + size;
  int* ptr = dst;
  while(ptr < maxPtr)
    *ptr++ = val;
}

bool copy_pixels_internal(const void* src, int src_w, int src_h, int src_x, int src_y,
    void* dst, int dst_w, int dst_h, int dst_x, int dst_y,
    int width, int height, bool fill_blank, int color)
{
  int left;
  int line;
  size_t line_stride;
  int src_stride;
  int src_pos;
  int dst_pos;
  size_t dst_blank_length;

  // Sanitize
  if (src_x < 0) {
    width -= src_x;
    dst_x -= src_x;
    src_x = 0;
  }
  if (dst_x < 0) {
    width -= dst_x;
    src_x -= dst_x;
    dst_x = 0;
  }
  if (width <= 0) {
    return false;
  }
  if (src_y < 0) {
    height -= src_y;
    dst_y -= src_y;
    src_y = 0;
  }
  if (dst_y < 0) {
    height -= dst_y;
    src_y -= dst_y;
    dst_y = 0;
  }
  if (height <= 0) {
    return false;
  }
  left = src_x + width - src_w;
  if (left > 0) {
    width -= left;
  }
  left = dst_x + width - dst_w;
  if (left > 0) {
    width -= left;
  }
  if (width <= 0) {
    return false;
  }
  left = src_y + height - src_h;
  if (left > 0) {
    height -= left;
  }
  left = dst_y + height - dst_h;
  if (left > 0) {
    height -= left;
  }
  if (height <= 0) {
    return false;
  }

  // Init
  line_stride = (size_t) (width * 4);
  src_stride = src_w * 4;
  src_pos = src_y * src_stride + src_x * 4;
  dst_pos = 0;

  dst_blank_length = (size_t) (dst_y * dst_w + dst_x) * 4;
  // Fill start blank if necessary
  if (fill_blank) {
    memset_int((int *) (dst + dst_pos), color, dst_blank_length / 4);
  }

  // First line
  dst_pos += dst_blank_length;
  memcpy(dst + dst_pos, src + src_pos, line_stride);
  dst_pos += line_stride;
  src_pos += src_stride;

  // Other lines
  dst_blank_length = (size_t) ((dst_w - width) * 4);
  for (line = 1; line < height; line++) {
    if (fill_blank) {
      memset_int((int *) (dst + dst_pos), color, dst_blank_length / 4);
    }
    dst_pos += dst_blank_length;
    memcpy(dst + dst_pos, src + src_pos, line_stride);
    dst_pos += line_stride;
    src_pos += src_stride;
  }

  // Fill left blank if necessary
  if (fill_blank) {
    memset_int((int *) (dst + dst_pos), color, (size_t) (dst_w * dst_h * 4 - dst_pos) / 4);
  }

  return true;
}

void copy_pixels(const void* src, int src_w, int src_h, int src_x, int src_y,
    void* dst, int dst_w, int dst_h, int dst_x, int dst_y,
    int width, int height, bool fill_blank, int default_color)
{
  int color = 0;
  if (fill_blank) {
    color = convert_color(default_color);
  }

  if (!copy_pixels_internal(src, src_w, src_h, src_x, src_y, dst, dst_w, dst_h, dst_x,
      dst_y, width, height, fill_blank, color) && fill_blank) {
    memset_int(dst, color, (size_t) (dst_w * dst_h));
  }
}

#define IMAGE_DIRTY_FULL_UPLOAD_PERCENT 60u

bool image_rect_is_empty(const ImageRect* rect)
{
  return rect->right <= rect->left || rect->bottom <= rect->top;
}

void image_rect_clear(ImageRect* rect)
{
  rect->left = 0;
  rect->top = 0;
  rect->right = 0;
  rect->bottom = 0;
}

void image_rect_set_full(ImageRect* rect, unsigned int width, unsigned int height)
{
  rect->left = 0;
  rect->top = 0;
  rect->right = width;
  rect->bottom = height;
}

void image_rect_add_rect(ImageRect* rect, const ImageRect* other)
{
  if (image_rect_is_empty(other)) return;
  if (image_rect_is_empty(rect)) {
    *rect = *other;
    return;
  }
  if (other->left < rect->left) rect->left = other->left;
  if (other->top < rect->top) rect->top = other->top;
  if (other->right > rect->right) rect->right = other->right;
  if (other->bottom > rect->bottom) rect->bottom = other->bottom;
}

void image_rect_add(ImageRect* rect, unsigned int left, unsigned int top,
                    unsigned int width, unsigned int height,
                    unsigned int canvas_width, unsigned int canvas_height)
{
  if (width == 0 || height == 0 || left >= canvas_width || top >= canvas_height) return;
  ImageRect other = {left, top, left + width, top + height};
  if (other.right < left || other.right > canvas_width) other.right = canvas_width;
  if (other.bottom < top || other.bottom > canvas_height) other.bottom = canvas_height;
  image_rect_add_rect(rect, &other);
}

void image_copy_rect(unsigned char* dst, const unsigned char* src,
                     unsigned int canvas_width, const ImageRect* rect)
{
  if (image_rect_is_empty(rect)) return;
  const size_t stride = (size_t) canvas_width * 4u;
  const size_t offset = (size_t) rect->top * stride + (size_t) rect->left * 4u;
  const size_t row = (size_t) (rect->right - rect->left) * 4u;
  if (rect->left == 0 && rect->right == canvas_width) {
    memcpy(dst + offset, src + offset, row * (rect->bottom - rect->top));
    return;
  }
  dst += offset;
  src += offset;
  for (unsigned int y = rect->top; y < rect->bottom; ++y) {
    memcpy(dst, src, row);
    dst += stride;
    src += stride;
  }
}

void image_fill_rect(unsigned char* canvas, unsigned int canvas_width,
                     const ImageRect* rect, const unsigned char rgba[4])
{
  if (image_rect_is_empty(rect)) return;
  const size_t stride = (size_t) canvas_width * 4u;
  const size_t row = (size_t) (rect->right - rect->left) * 4u;
  unsigned char* first = canvas + (size_t) rect->top * stride + (size_t) rect->left * 4u;
  if (rgba[0] == 0 && rgba[1] == 0 && rgba[2] == 0 && rgba[3] == 0) {
    for (unsigned int y = rect->top; y < rect->bottom; ++y, first += stride) {
      memset(first, 0, row);
    }
    return;
  }
  for (size_t x = 0; x < row; x += 4u) memcpy(first + x, rgba, 4u);
  unsigned char* line = first + stride;
  for (unsigned int y = rect->top + 1u; y < rect->bottom; ++y, line += stride) {
    memcpy(line, first, row);
  }
}

unsigned char* image_get_upload_pixels(unsigned char* canvas, unsigned int width,
                                       unsigned int height, ImageRect* dirty, bool init,
                                       unsigned char** staging, size_t* staging_size,
                                       int* x, int* y, int* upload_width, int* upload_height)
{
  if (canvas == NULL || width == 0 || height == 0) return NULL;
  if (init) image_rect_set_full(dirty, width, height);
  if (image_rect_is_empty(dirty)) return NULL;

  unsigned int left = dirty->left;
  unsigned int top = dirty->top;
  unsigned int dirty_width = dirty->right - left;
  unsigned int dirty_height = dirty->bottom - top;
  const uint64_t dirty_area = (uint64_t) dirty_width * dirty_height;
  const uint64_t canvas_area = (uint64_t) width * height;
  const size_t canvas_stride = (size_t) width * 4u;

  // Avoid an almost full-frame staging copy. Full-width rows are already
  // contiguous, and large narrow rectangles are cheaper to upload directly as
  // the complete canvas.
  if (dirty_width != width &&
      dirty_area * 100u >= canvas_area * IMAGE_DIRTY_FULL_UPLOAD_PERCENT) {
    left = 0;
    top = 0;
    dirty_width = width;
    dirty_height = height;
  }

  unsigned char* pixels;
  if (left == 0 && dirty_width == width) {
    pixels = canvas + (size_t) top * canvas_stride;
  } else {
    const size_t row_size = (size_t) dirty_width * 4u;
    const size_t upload_size = row_size * dirty_height;
    if (*staging_size < upload_size) {
      unsigned char* replacement = (unsigned char*) realloc(*staging, upload_size);
      if (replacement == NULL) {
        // Keep the GPU image correct under memory pressure. The full canvas is
        // contiguous and requires no staging allocation.
        left = 0;
        top = 0;
        dirty_width = width;
        dirty_height = height;
        pixels = canvas;
        goto UploadReady;
      }
      *staging = replacement;
      *staging_size = upload_size;
    }
    const unsigned char* source = canvas + (size_t) top * canvas_stride + (size_t) left * 4u;
    unsigned char* destination = *staging;
    for (unsigned int row = 0; row < dirty_height; ++row) {
      memcpy(destination, source, row_size);
      destination += row_size;
      source += canvas_stride;
    }
    pixels = *staging;
  }

UploadReady:
  *x = (int) left;
  *y = (int) top;
  *upload_width = (int) dirty_width;
  *upload_height = (int) dirty_height;
  image_rect_clear(dirty);
  return pixels;
}

#ifndef _WIN32
unsigned char* image_read_fd(int fd, size_t* length)
{
  struct stat st;
  if (fd < 0 || length == NULL || fstat(fd, &st) != 0 || st.st_size < 0) return NULL;
  size_t capacity = (size_t) st.st_size;
  if ((off_t) capacity != st.st_size) return NULL;
  if (capacity == 0) capacity = 64u * 1024u;
  unsigned char* buffer = (unsigned char*) malloc(capacity);
  if (buffer == NULL) return NULL;

  size_t len = 0;
  for (;;) {
    if (len == capacity) {
      // Allocate exactly once for a stable file: only probe for growth after fstat.
      unsigned char probe;
      const ssize_t extra = pread(fd, &probe, 1, (off_t) len);
      if (extra == 0) break;
      if (extra < 0) {
        if (errno == EINTR) continue;
        free(buffer);
        return NULL;
      }
      if (capacity > SIZE_MAX / 2) {
        free(buffer);
        return NULL;
      }
      unsigned char* replacement = (unsigned char*) realloc(buffer, capacity * 2);
      if (replacement == NULL) {
        free(buffer);
        return NULL;
      }
      buffer = replacement;
      capacity *= 2;
      buffer[len++] = probe;
      continue;
    }
    const ssize_t read = pread(fd, buffer + len, capacity - len, (off_t) len);
    if (read < 0) {
      if (errno == EINTR) continue;
      free(buffer);
      return NULL;
    }
    if (read == 0) break;
    len += (size_t) read;
  }
  *length = len;
  return buffer;
}
#endif

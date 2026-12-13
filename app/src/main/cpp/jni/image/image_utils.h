//
// Created by Hippo on 12/27/2015.
//

#ifndef IMAGE_IMAGE_UTILS_H
#define IMAGE_IMAGE_UTILS_H

#include <stdbool.h>
#include <stddef.h>

void copy_pixels(const void* src, int src_w, int src_h, int src_x, int src_y,
    void* dst, int dst_w, int dst_h, int dst_x, int dst_y,
    int width, int height, bool fill_blank, int default_color);

// A rectangle of an RGBA canvas: [left, right) x [top, bottom). Empty when right <= left
// or bottom <= top. Animated decoders use it as a bounding box of changed pixels.
typedef struct {
  unsigned int left;
  unsigned int top;
  unsigned int right;
  unsigned int bottom;
} ImageRect;

bool image_rect_is_empty(const ImageRect* rect);
void image_rect_clear(ImageRect* rect);
void image_rect_set_full(ImageRect* rect, unsigned int width, unsigned int height);
// Grows rect to also cover the given area, clipped to the canvas.
void image_rect_add(ImageRect* rect, unsigned int left, unsigned int top,
                    unsigned int width, unsigned int height,
                    unsigned int canvas_width, unsigned int canvas_height);
void image_rect_add_rect(ImageRect* rect, const ImageRect* other);
// Copies the rectangle between two RGBA canvases of the same width.
void image_copy_rect(unsigned char* dst, const unsigned char* src,
                     unsigned int canvas_width, const ImageRect* rect);
// Fills the rectangle of an RGBA canvas with one pixel value.
void image_fill_rect(unsigned char* canvas, unsigned int canvas_width,
                     const ImageRect* rect, const unsigned char rgba[4]);

// Returns pixels for the accumulated dirty rectangle of an RGBA canvas and clears it, or NULL
// when nothing changed. Rows that are not full width are packed into the staging buffer,
// unless the rectangle is nearly the whole canvas. The canvas must stay locked until the GL
// upload has completed.
unsigned char* image_get_upload_pixels(unsigned char* canvas, unsigned int width,
                                       unsigned int height, ImageRect* dirty, bool init,
                                       unsigned char** staging, size_t* staging_size,
                                       int* x, int* y, int* upload_width, int* upload_height);

// Reads a whole file from offset 0 with pread(), leaving the descriptor's offset alone.
// Returns a malloc()ed buffer the caller owns, or NULL on failure.
unsigned char* image_read_fd(int fd, size_t* length);

#endif //IMAGE_IMAGE_UTILS_H

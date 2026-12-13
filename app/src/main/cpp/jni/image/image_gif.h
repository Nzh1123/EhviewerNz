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

#ifndef IMAGE_IMAGE_GIF_H
#define IMAGE_IMAGE_GIF_H

#include "config.h"
#ifdef IMAGE_SUPPORT_GIF

#include <pthread.h>
#include <stdbool.h>
#include <stddef.h>

#include "patch_head_input_stream.h"
#include "image_seek.h"
#include "image_utils.h"
#include "gif_lib.h"
#include "../utils.h"

#define IMAGE_GIF_DECODER_DESCRIPTION ("giflib " MAKESTRING(STRINGIZE, GIFLIB_MAJOR) "." \
                                       MAKESTRING(STRINGIZE, GIFLIB_MINOR) "." \
                                       MAKESTRING(STRINGIZE, GIFLIB_RELEASE))

#define IMAGE_GIF_MAGIC_NUMBER_0 0x47
#define IMAGE_GIF_MAGIC_NUMBER_1 0x49

typedef struct
{
  const unsigned char* data;
  size_t length;
  size_t position;
} GifMemoryReader;

typedef struct
{
  // Frame rectangle clipped to the canvas; empty when the frame lies outside it.
  ImageRect rect;
  // Offset of the image descriptor, just after its separator byte.
  size_t descriptor;
  int transparent;
  int disposal;
  int delay;
  int start;
  // Latest frame at or before this one whose composition does not depend on earlier frames.
  unsigned int replay_start;
} GIF_FRAME_INFO;

// Frames are decoded on demand from the encoded file, which stays in memory. Only the
// structure is scanned up front, so memory no longer grows with the frame count.
//
// The published front canvas is read by the GL thread under frame_buffer_mutex. Frames are
// composed into the back canvas, which is then swapped in. back_diff bounds the pixels where
// the two canvases differ; it is unaffected by a swap, so bringing the back canvas up to date
// copies only that rectangle instead of the whole canvas.
typedef struct
{
  unsigned char* data;
  size_t length;
  GifMemoryReader reader;
  GifFileType* gif_file;
  unsigned int width;
  unsigned int height;
  size_t canvas_size;
  unsigned int frame_count;
  GIF_FRAME_INFO* frames;
  int total_duration;
  // The initial canvas and DISPOSE_BACKGROUND fill: the background colour for opaque GIFs,
  // otherwise transparent.
  unsigned char fill[4];
  bool opaque;
  GifPixelType* line;
  size_t line_capacity;

  unsigned char* front;
  unsigned int front_frame;
  // Pixels under the front frame's rectangle before it was drawn, for DISPOSE_PREVIOUS.
  unsigned char* front_restore;
  bool front_restore_valid;
  unsigned char* back;
  unsigned int back_frame;
  unsigned char* back_restore;
  bool back_restore_valid;
  ImageRect back_diff;

  bool frame_prepared;
  bool prepared_looped;
  // Changed since the last GL upload. Guarded by frame_buffer_mutex.
  ImageRect dirty;
  unsigned char* upload_buffer;
  size_t upload_buffer_size;
  ImageSeekCache seek_cache;
  pthread_mutex_t frame_buffer_mutex;
  bool frame_buffer_mutex_initialized;
} GIF;

void* GIF_decode(JNIEnv* env, PatchHeadInputStream* patch_head_input_stream, bool partially);
// Takes ownership of data. With animated_only, a single-frame GIF is rejected right after
// the structure scan, before any canvas is allocated.
void* GIF_decode_buffer(unsigned char* data, size_t length, bool animated_only);
bool GIF_complete(JNIEnv* env, GIF* gif);
bool GIF_is_completed(GIF* gif);
void* GIF_get_pixels(GIF* gif);
// Returns tightly packed pixels for the frames presented since the last upload, or NULL.
// The caller must hold the pixel mutex until the GL upload has completed.
void* GIF_get_upload_pixels(GIF* gif, bool init, int* x, int* y, int* width, int* height);
int GIF_get_width(GIF* gif);
int GIF_get_height(GIF* gif);
int GIF_get_byte_count(GIF* gif);
void GIF_render(GIF* gif, int src_x, int src_y,
    void* dst, int dst_w, int dst_h, int dst_x, int dst_y,
    int width, int height, bool fill_blank, int default_color);
void GIF_advance(GIF* gif);
bool GIF_advance_and_get_looped(GIF* gif);
bool GIF_prepare_next_frame(GIF* gif);
bool GIF_present_prepared_frame(GIF* gif);
int GIF_seek_to(GIF* gif, int position_ms,
                ImageSeekCancelled cancelled, void* context);
// Publishes at most one newly composed frame, retaining the cursor for the next call.
int GIF_seek_step(GIF* gif, int position_ms);
int GIF_get_current_position(GIF* gif);
int GIF_get_total_duration(GIF* gif);
void GIF_lock_pixels(GIF* gif);
void GIF_unlock_pixels(GIF* gif);
int GIF_get_delay(GIF* gif);
int GIF_get_frame_count(GIF* gif);
bool GIF_is_opaque(GIF* gif);
void GIF_recycle(JNIEnv* env, GIF* gif);

#endif // IMAGE_SUPPORT_GIF

#endif // IMAGE_IMAGE_GIF_H

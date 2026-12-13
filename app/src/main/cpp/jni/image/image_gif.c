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

#include "config.h"
#ifdef IMAGE_SUPPORT_GIF

#include <limits.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "image_gif.h"
#include "image_utils.h"
#include "../log.h"
#include "../utils.h"

#define GIF_DEFAULT_FRAME_DELAY 100
#define GIF_NO_FRAME UINT_MAX
#define GIF_INITIAL_FRAME_CAPACITY 16u

// giflib reads each sub-block separately; serve it from memory.
static int memory_read_fun(GifFileType* gif_file, GifByteType* bytes, int size)
{
  GifMemoryReader* reader = gif_file->UserData;
  if (reader == NULL || size <= 0 || reader->position >= reader->length) return 0;
  size_t count = reader->length - reader->position;
  if (count > (size_t) size) count = (size_t) size;
  memcpy(bytes, reader->data + reader->position, count);
  reader->position += count;
  return (int) count;
}

// Each DGifGetImageDesc() appends a SavedImage; frames are decoded one at a time instead.
static void forget_saved_images(GifFileType* gif_file)
{
  GifFreeSavedImages(gif_file);
  gif_file->SavedImages = NULL;
  gif_file->ImageCount = 0;
}

static void set_frame_rect(GIF* gif, GIF_FRAME_INFO* frame, const GifImageDesc* desc)
{
  image_rect_clear(&frame->rect);
  if (desc->Left < 0 || desc->Top < 0 || desc->Width <= 0 || desc->Height <= 0) return;
  image_rect_add(&frame->rect, (unsigned int) desc->Left, (unsigned int) desc->Top,
                 (unsigned int) desc->Width, (unsigned int) desc->Height,
                 gif->width, gif->height);
}

static bool append_frame(GIF* gif, size_t* capacity, const GIF_FRAME_INFO* frame)
{
  if (gif->frame_count == *capacity) {
    if (*capacity > UINT_MAX / 2u) return false;
    const size_t grown = *capacity == 0 ? GIF_INITIAL_FRAME_CAPACITY : *capacity * 2u;
    GIF_FRAME_INFO* frames = (GIF_FRAME_INFO*) realloc(gif->frames, grown * sizeof(GIF_FRAME_INFO));
    if (frames == NULL) return false;
    gif->frames = frames;
    *capacity = grown;
  }
  gif->frames[gif->frame_count++] = *frame;
  return true;
}

// Records every complete frame's descriptor offset and graphics control block without
// decompressing any pixels. A truncated tail keeps the frames read before it.
static bool scan_frames(GIF* gif)
{
  GifFileType* gif_file = gif->gif_file;
  size_t capacity = 0;
  GraphicsControlBlock gcb;
  bool has_gcb = false;

  for (;;) {
    GifRecordType type;
    if (DGifGetRecordType(gif_file, &type) == GIF_ERROR) break;

    if (type == IMAGE_DESC_RECORD_TYPE) {
      GIF_FRAME_INFO frame;
      memset(&frame, 0, sizeof(frame));
      frame.descriptor = gif->reader.position;
      if (DGifGetImageDesc(gif_file) == GIF_ERROR) break;
      const GifImageDesc desc = gif_file->Image;
      forget_saved_images(gif_file);

      int code_size;
      GifByteType* block = NULL;
      bool complete = DGifGetCode(gif_file, &code_size, &block) == GIF_OK;
      while (complete && block != NULL) {
        complete = DGifGetCodeNext(gif_file, &block) == GIF_OK;
      }
      if (!complete) break;

      set_frame_rect(gif, &frame, &desc);
      if (has_gcb) {
        frame.transparent = gcb.TransparentColor;
        frame.disposal = gcb.DisposalMode;
        const int delay = gcb.DelayTime * 10;
        // Match browsers and android-gif-drawable for missing or unrealistic delays.
        frame.delay = delay <= 10 ? GIF_DEFAULT_FRAME_DELAY : delay;
      } else {
        frame.transparent = NO_TRANSPARENT_COLOR;
        frame.disposal = DISPOSE_DO_NOT;
        frame.delay = GIF_DEFAULT_FRAME_DELAY;
      }
      // Undefined disposal codes are treated as "not specified".
      if (frame.disposal < DISPOSAL_UNSPECIFIED || frame.disposal > DISPOSE_PREVIOUS) {
        frame.disposal = DISPOSAL_UNSPECIFIED;
      }
      if (!append_frame(gif, &capacity, &frame)) {
        WTF_OM;
        return false;
      }
      if (desc.Width > 0 && (size_t) desc.Width > gif->line_capacity) {
        gif->line_capacity = (size_t) desc.Width;
      }
      has_gcb = false;
    } else if (type == EXTENSION_RECORD_TYPE) {
      int code;
      GifByteType* extension = NULL;
      if (DGifGetExtension(gif_file, &code, &extension) == GIF_ERROR) break;
      if (code == GRAPHICS_EXT_FUNC_CODE && extension != NULL
          && DGifExtensionToGCB(extension[0], extension + 1, &gcb) == GIF_OK) {
        has_gcb = true;
      }
      bool complete = true;
      while (complete && extension != NULL) {
        complete = DGifGetExtensionNext(gif_file, &extension) == GIF_OK;
      }
      if (!complete) break;
    } else {
      // TERMINATE_RECORD_TYPE, or garbage after the last frame.
      break;
    }
  }
  return true;
}

static bool covers_canvas(const GIF* gif, const GIF_FRAME_INFO* frame)
{
  return frame->rect.left == 0 && frame->rect.top == 0
      && frame->rect.right == gif->width && frame->rect.bottom == gif->height;
}

// A frame starts an independent composition when the canvas before it is known to be all
// fill, or when it paints every pixel itself and needs no DISPOSE_PREVIOUS backup.
static void generate_timeline(GIF* gif)
{
  int duration = 0;
  unsigned int replay_start = 0;
  bool canvas_is_fill = true;
  for (unsigned int i = 0; i < gif->frame_count; ++i) {
    GIF_FRAME_INFO* frame = &gif->frames[i];
    frame->start = duration;
    duration = duration > INT_MAX - frame->delay ? INT_MAX : duration + frame->delay;

    const bool paints_everything = covers_canvas(gif, frame) && frame->transparent < 0;
    if (i == 0 || canvas_is_fill || (paints_everything && frame->disposal != DISPOSE_PREVIOUS)) {
      replay_start = i;
    }
    frame->replay_start = replay_start;

    // The canvas after this frame's disposal, i.e. before the next frame.
    if (frame->disposal == DISPOSE_PREVIOUS || image_rect_is_empty(&frame->rect)) {
      // Unchanged.
    } else if (frame->disposal == DISPOSE_BACKGROUND) {
      canvas_is_fill = canvas_is_fill || covers_canvas(gif, frame);
    } else {
      canvas_is_fill = false;
    }
  }
  gif->total_duration = duration;
}

static void choose_fill(GIF* gif)
{
  const ColorMapObject* map = gif->gif_file->SColorMap;
  const int background = gif->gif_file->SBackGroundColor;
  memset(gif->fill, 0, sizeof(gif->fill));
  gif->opaque = false;
  // Like android-gif-drawable: an opaque GIF shows its background colour where no frame has
  // painted yet; a GIF with transparency starts out transparent. Frames never paint
  // translucent pixels, so the canvas is opaque exactly when this fill is.
  if (map != NULL && gif->frames[0].transparent < 0
      && background >= 0 && background < map->ColorCount) {
    const GifColorType color = map->Colors[background];
    gif->fill[0] = color.Red;
    gif->fill[1] = color.Green;
    gif->fill[2] = color.Blue;
    gif->fill[3] = 0xff;
    gif->opaque = true;
  }
}

// Decodes one frame straight onto a canvas. Returns the number of rows decoded, or -1 if
// the frame header cannot be read. A frame whose data is damaged keeps the rows decoded
// before the damage, as browsers do.
static int draw_frame(GIF* gif, unsigned int index, unsigned char* canvas)
{
  const GIF_FRAME_INFO* frame = &gif->frames[index];
  GifFileType* gif_file = gif->gif_file;
  gif->reader.position = frame->descriptor;
  if (DGifGetImageDesc(gif_file) == GIF_ERROR) return -1;
  forget_saved_images(gif_file);

  const GifImageDesc* desc = &gif_file->Image;
  if (desc->Width <= 0 || desc->Height <= 0) return 0;
  if ((size_t) desc->Width > gif->line_capacity) return -1;

  // Opaque palette colours; zero marks the transparent and out-of-range indices, which
  // leave the canvas untouched.
  uint32_t palette[256];
  memset(palette, 0, sizeof(palette));
  const ColorMapObject* map = desc->ColorMap != NULL ? desc->ColorMap : gif_file->SColorMap;
  if (map != NULL) {
    const int count = MIN(map->ColorCount, 256);
    for (int i = 0; i < count; ++i) {
      if (i == frame->transparent) continue;
      const unsigned char rgba[4] = {map->Colors[i].Red, map->Colors[i].Green,
                                     map->Colors[i].Blue, 0xff};
      memcpy(&palette[i], rgba, sizeof(rgba));
    }
  }

  static const int interlaced_offset[] = {0, 4, 2, 1};
  static const int interlaced_jump[] = {8, 8, 4, 2};
  const int passes = desc->Interlace ? 4 : 1;
  const size_t stride = (size_t) gif->width * 4u;
  const unsigned int left = (unsigned int) desc->Left;
  const unsigned int count = left < gif->width
      ? (unsigned int) MIN((unsigned int) desc->Width, gif->width - left) : 0u;
  int decoded = 0;
  for (int pass = 0; pass < passes; ++pass) {
    const int first = desc->Interlace ? interlaced_offset[pass] : 0;
    const int jump = desc->Interlace ? interlaced_jump[pass] : 1;
    for (int row = first; row < desc->Height; row += jump) {
      if (DGifGetLine(gif_file, gif->line, desc->Width) == GIF_ERROR) return decoded;
      ++decoded;
      const unsigned int y = (unsigned int) desc->Top + (unsigned int) row;
      if (count == 0 || y >= gif->height) continue;
      unsigned char* destination = canvas + (size_t) y * stride + (size_t) left * 4u;
      for (unsigned int x = 0; x < count; ++x) {
        const uint32_t color = palette[gif->line[x]];
        if (color != 0) memcpy(destination + (size_t) x * 4u, &color, 4u);
      }
    }
  }
  return decoded;
}

// Draws a frame onto the back canvas, whose content must be the canvas just before it.
static bool draw_into_back(GIF* gif, unsigned int index, int* rows)
{
  const GIF_FRAME_INFO* frame = &gif->frames[index];
  gif->back_restore_valid = false;
  if (frame->disposal == DISPOSE_PREVIOUS && !image_rect_is_empty(&frame->rect)) {
    if (gif->back_restore == NULL) {
      gif->back_restore = (unsigned char*) malloc(gif->canvas_size);
      if (gif->back_restore == NULL) {
        WTF_OM;
        return false;
      }
    }
    image_copy_rect(gif->back_restore, gif->back, gif->width, &frame->rect);
    gif->back_restore_valid = true;
  }
  const int decoded = draw_frame(gif, index, gif->back);
  if (decoded < 0) {
    LOGE(MSG("Can't read GIF frame %u"), index);
    return false;
  }
  image_rect_add_rect(&gif->back_diff, &frame->rect);
  gif->back_frame = index;
  if (rows != NULL) *rows = decoded;
  return true;
}

// Composes the frame after the front one: the back canvas catches up with the front canvas
// by copying only where they differ, then the front frame's disposal is applied.
static bool compose_from_front(GIF* gif, unsigned int index)
{
  image_copy_rect(gif->back, gif->front, gif->width, &gif->back_diff);
  image_rect_clear(&gif->back_diff);
  const GIF_FRAME_INFO* previous = &gif->frames[gif->front_frame];
  if (!image_rect_is_empty(&previous->rect)) {
    if (previous->disposal == DISPOSE_BACKGROUND) {
      image_fill_rect(gif->back, gif->width, &previous->rect, gif->fill);
      image_rect_add_rect(&gif->back_diff, &previous->rect);
    } else if (previous->disposal == DISPOSE_PREVIOUS && gif->front_restore_valid) {
      image_copy_rect(gif->back, gif->front_restore, gif->width, &previous->rect);
      image_rect_add_rect(&gif->back_diff, &previous->rect);
    }
  }
  return draw_into_back(gif, index, NULL);
}

// Composes a frame that starts an independent composition, such as frame zero of a loop.
static bool compose_from_fill(GIF* gif, unsigned int index, int* rows)
{
  ImageRect full;
  image_rect_set_full(&full, gif->width, gif->height);
  image_fill_rect(gif->back, gif->width, &full, gif->fill);
  gif->back_diff = full;
  return draw_into_back(gif, index, rows);
}

static void publish(GIF* gif)
{
  GIF_lock_pixels(gif);
  unsigned char* canvas = gif->front;
  gif->front = gif->back;
  gif->back = canvas;
  canvas = gif->front_restore;
  gif->front_restore = gif->back_restore;
  gif->back_restore = canvas;
  const bool restore_valid = gif->front_restore_valid;
  gif->front_restore_valid = gif->back_restore_valid;
  gif->back_restore_valid = restore_valid;
  const unsigned int frame = gif->front_frame;
  gif->front_frame = gif->back_frame;
  gif->back_frame = frame;
  // The canvases differ only within back_diff, which is exactly what the GPU has to update.
  image_rect_add_rect(&gif->dirty, &gif->back_diff);
  GIF_unlock_pixels(gif);
}

void* GIF_decode(JNIEnv* env, PatchHeadInputStream* patch_head_input_stream, bool partially)
{
  size_t length = 0;
  unsigned char* data = (unsigned char*) read_patch_head_input_stream_all(
      env, patch_head_input_stream, &length);
  close_patch_head_input_stream(env, patch_head_input_stream);
  destroy_patch_head_input_stream(env, &patch_head_input_stream);
  (void) partially;
  if (data == NULL) return NULL;
  return GIF_decode_buffer(data, length, false);
}

void* GIF_decode_buffer(unsigned char* data, size_t length, bool animated_only)
{
  if (data == NULL) return NULL;
  GIF* gif = (GIF*) calloc(1, sizeof(GIF));
  if (gif == NULL) {
    WTF_OM;
    free(data);
    return NULL;
  }
  gif->data = data;
  gif->length = length;
  gif->reader.data = data;
  gif->reader.length = length;
  gif->front_frame = GIF_NO_FRAME;
  gif->back_frame = GIF_NO_FRAME;

  int error = 0;
  gif->gif_file = DGifOpen(&gif->reader, &memory_read_fun, &error);
  if (gif->gif_file == NULL) {
    LOGE(MSG("GIF open error code %d"), error);
    GIF_recycle(NULL, gif);
    return NULL;
  }
  if (gif->gif_file->SWidth <= 0 || gif->gif_file->SHeight <= 0) {
    LOGE(MSG("Invalid GIF canvas size"));
    GIF_recycle(NULL, gif);
    return NULL;
  }
  gif->width = (unsigned int) gif->gif_file->SWidth;
  gif->height = (unsigned int) gif->gif_file->SHeight;
  gif->canvas_size = (size_t) gif->width * gif->height * 4u;

  if (!scan_frames(gif) || gif->frame_count == 0) {
    LOGE(MSG("No GIF frame"));
    GIF_recycle(NULL, gif);
    return NULL;
  }
  if (animated_only && gif->frame_count < 2) {
    GIF_recycle(NULL, gif);
    return NULL;
  }
  choose_fill(gif);
  generate_timeline(gif);

  gif->line = (GifPixelType*) malloc(MAX(gif->line_capacity, (size_t) 1));
  gif->front = (unsigned char*) malloc(gif->canvas_size);
  gif->back = (unsigned char*) malloc(gif->canvas_size);
  if (gif->line == NULL || gif->front == NULL || gif->back == NULL) {
    WTF_OM;
    GIF_recycle(NULL, gif);
    return NULL;
  }
  if (pthread_mutex_init(&gif->frame_buffer_mutex, NULL) != 0) {
    GIF_recycle(NULL, gif);
    return NULL;
  }
  gif->frame_buffer_mutex_initialized = true;

  // A first frame without a single decodable row is left to the platform decoder.
  int rows = 0;
  if (!compose_from_fill(gif, 0, &rows)
      || (rows == 0 && !image_rect_is_empty(&gif->frames[0].rect))) {
    LOGE(MSG("Can't decode the first GIF frame"));
    GIF_recycle(NULL, gif);
    return NULL;
  }
  publish(gif);
  return gif;
}

bool GIF_complete(JNIEnv* env, GIF* gif)
{
  (void) env;
  (void) gif;
  return true;
}

bool GIF_is_completed(GIF* gif)
{
  (void) gif;
  return true;
}

void* GIF_get_pixels(GIF* gif)
{
  return gif == NULL ? NULL : gif->front;
}

void* GIF_get_upload_pixels(GIF* gif, bool init, int* x, int* y, int* width, int* height)
{
  if (gif == NULL) return NULL;
  return image_get_upload_pixels(gif->front, gif->width, gif->height, &gif->dirty, init,
                                 &gif->upload_buffer, &gif->upload_buffer_size,
                                 x, y, width, height);
}

int GIF_get_width(GIF* gif)
{
  return (int) gif->width;
}

int GIF_get_height(GIF* gif)
{
  return (int) gif->height;
}

int GIF_get_byte_count(GIF* gif)
{
  size_t size = sizeof(GIF) + gif->length + gif->line_capacity
      + (size_t) gif->frame_count * sizeof(GIF_FRAME_INFO) + gif->upload_buffer_size;
  if (gif->front != NULL) size += gif->canvas_size;
  if (gif->back != NULL) size += gif->canvas_size;
  if (gif->front_restore != NULL) size += gif->canvas_size;
  if (gif->back_restore != NULL) size += gif->canvas_size;
  size += image_seek_cache_size(&gif->seek_cache);
  return size > INT_MAX ? INT_MAX : (int) size;
}

void GIF_render(GIF* gif, int src_x, int src_y,
    void* dst, int dst_w, int dst_h, int dst_x, int dst_y,
    int width, int height, bool fill_blank, int default_color)
{
  GIF_lock_pixels(gif);
  copy_pixels(gif->front, (int) gif->width, (int) gif->height, src_x, src_y,
      dst, dst_w, dst_h, dst_x, dst_y,
      width, height, fill_blank, default_color);
  GIF_unlock_pixels(gif);
}

void GIF_lock_pixels(GIF* gif)
{
  if (gif != NULL && gif->frame_buffer_mutex_initialized) {
    pthread_mutex_lock(&gif->frame_buffer_mutex);
  }
}

void GIF_unlock_pixels(GIF* gif)
{
  if (gif != NULL && gif->frame_buffer_mutex_initialized) {
    pthread_mutex_unlock(&gif->frame_buffer_mutex);
  }
}

bool GIF_prepare_next_frame(GIF* gif)
{
  if (gif == NULL || gif->frame_count <= 1 || gif->front_frame >= gif->frame_count) {
    return false;
  }
  if (gif->frame_prepared) return true;
  // The next frame is composed off-screen and published only at its presentation deadline.
  const unsigned int next = gif->front_frame + 1u >= gif->frame_count ? 0u : gif->front_frame + 1u;
  const bool composed = next == 0
      ? compose_from_fill(gif, 0, NULL) : compose_from_front(gif, next);
  if (!composed) return false;
  gif->prepared_looped = next == 0;
  gif->frame_prepared = true;
  return true;
}

bool GIF_present_prepared_frame(GIF* gif)
{
  if (gif == NULL || !gif->frame_prepared) return false;
  publish(gif);
  gif->frame_prepared = false;
  return gif->prepared_looped;
}

bool GIF_advance_and_get_looped(GIF* gif)
{
  if (!GIF_prepare_next_frame(gif)) return false;
  return GIF_present_prepared_frame(gif);
}

void GIF_advance(GIF* gif)
{
  GIF_advance_and_get_looped(gif);
}

static unsigned int gif_frame_at_position(GIF* gif, int position_ms)
{
  if (position_ms < 0) position_ms = 0;
  if (position_ms >= gif->total_duration) position_ms = gif->total_duration - 1;
  unsigned int target = 0;
  unsigned int end = gif->frame_count;
  while (target + 1u < end) {
    const unsigned int middle = target + (end - target) / 2u;
    if (gif->frames[middle].start <= position_ms) target = middle;
    else end = middle;
  }
  return target;
}

static void store_front(GIF* gif)
{
  image_seek_cache_store(&gif->seek_cache, gif->front_frame, gif->front,
                         gif->front_restore_valid ? gif->front_restore : NULL,
                         gif->canvas_size);
}

int GIF_seek_step(GIF* gif, int position_ms)
{
  if (gif == NULL || gif->frame_count <= 1 || gif->total_duration <= 0
      || gif->front_frame >= gif->frame_count) return IMAGE_SEEK_FAILED;
  const unsigned int target = gif_frame_at_position(gif, position_ms);
  gif->frame_prepared = false;
  store_front(gif);
  if (gif->front_frame == target) return gif->frames[target].start;

  const unsigned int base = gif->frames[target].replay_start;
  const bool can_continue = gif->front_frame >= base && gif->front_frame <= target;
  const unsigned int first = can_continue ? gif->front_frame + 1u : base;
  const unsigned int restored = image_seek_cache_restore(&gif->seek_cache, first, target,
      gif->back, (void**) &gif->back_restore, gif->canvas_size);
  if (restored != IMAGE_SEEK_CACHE_MISS) {
    gif->back_restore_valid = gif->back_restore != NULL;
    gif->back_frame = restored;
    image_rect_set_full(&gif->back_diff, gif->width, gif->height);
    publish(gif);
  }
  if (gif->front_frame != target) {
    // Compose exactly one dependency and let the caller reread its live target.
    const bool next_in_chain = gif->front_frame >= base && gif->front_frame < target;
    const bool composed = next_in_chain
        ? compose_from_front(gif, gif->front_frame + 1u) : compose_from_fill(gif, base, NULL);
    if (!composed) return IMAGE_SEEK_FAILED;
    publish(gif);
    store_front(gif);
  }
  return gif->frames[gif->front_frame].start;
}

int GIF_seek_to(GIF* gif, int position_ms,
                ImageSeekCancelled cancelled, void* context)
{
  if (gif == NULL || gif->frame_count <= 1 || gif->total_duration <= 0
      || gif->front_frame >= gif->frame_count) return IMAGE_SEEK_FAILED;
  const unsigned int target = gif_frame_at_position(gif, position_ms);
  const int frame_start = gif->frames[target].start;
  while (gif->front_frame != target) {
    if (cancelled != NULL && cancelled(context)) return IMAGE_SEEK_CANCELLED;
    if (GIF_seek_step(gif, frame_start) < 0) return IMAGE_SEEK_FAILED;
  }
  return frame_start;
}

int GIF_get_current_position(GIF* gif)
{
  if (gif == NULL || gif->front_frame >= gif->frame_count) return 0;
  return gif->frames[gif->front_frame].start;
}

int GIF_get_total_duration(GIF* gif)
{
  return gif != NULL && gif->frame_count > 1 ? gif->total_duration : 0;
}

int GIF_get_delay(GIF* gif)
{
  if (gif == NULL || gif->front_frame >= gif->frame_count) return 0;
  return gif->frames[gif->front_frame].delay;
}

int GIF_get_frame_count(GIF* gif)
{
  return gif == NULL ? 0 : (int) gif->frame_count;
}

bool GIF_is_opaque(GIF* gif)
{
  return gif != NULL && gif->opaque;
}

void GIF_recycle(JNIEnv* env, GIF* gif)
{
  (void) env;
  if (gif == NULL) return;
  image_seek_cache_clear(&gif->seek_cache);
  if (gif->gif_file != NULL) {
    int error;
    DGifCloseFile(gif->gif_file, &error);
    gif->gif_file = NULL;
  }
  free(gif->frames);
  free(gif->line);
  free(gif->front);
  free(gif->back);
  free(gif->front_restore);
  free(gif->back_restore);
  free(gif->upload_buffer);
  free(gif->data);
  if (gif->frame_buffer_mutex_initialized) {
    pthread_mutex_destroy(&gif->frame_buffer_mutex);
    gif->frame_buffer_mutex_initialized = false;
  }
  free(gif);
}

#endif // IMAGE_SUPPORT_GIF

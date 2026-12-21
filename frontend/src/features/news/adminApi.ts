import { ApiError, requestJson } from "../../shared/api/http";
import { csrf } from "../../shared/session/api";
import type { SessionBoundary } from "../../shared/session/SessionBoundary";
import { parseAsset, parsePost } from "./model";

export const adminNews = "/backoffice/news";

export async function newsWrite(boundary: SessionBoundary, path: string, body: object, signal: AbortSignal, method: "POST" | "PUT" = "POST", created = false) {
  const epoch = boundary.epoch;
  const token = await csrf(signal);
  signal.throwIfAborted();
  if (epoch !== boundary.epoch) throw new ApiError("http",403,"FORBIDDEN");
  const post = await requestJson(path,parsePost,signal,{method,body,csrf:token,expectedStatus:created?201:200});
  if (epoch !== boundary.epoch) throw new ApiError("http",403,"FORBIDDEN");
  return post;
}

export async function uploadImage(boundary: SessionBoundary, file: File, credit: string, signal: AbortSignal) {
  if (!["image/jpeg","image/png"].includes(file.type) || file.size>5*1024*1024) throw new ApiError("http",400,"NEWS_INVALID_IMAGE");
  const epoch=boundary.epoch;
  const token=await csrf(signal);
  if (epoch!==boundary.epoch) throw new ApiError("http",403,"FORBIDDEN");
  const response=await fetch(`/api/v1/backoffice/news-media?${new URLSearchParams({credit})}`,{
    method:"POST",credentials:"include",cache:"no-store",redirect:"error",signal,
    headers:{"Content-Type":file.type,"X-CSRF-TOKEN":token},body:file,
  });
  if (!response.ok || epoch!==boundary.epoch) throw new ApiError("http",response.status);
  return parseAsset(await response.json());
}

export function newsError(error: unknown) {
  if(error instanceof ApiError) {
    if(error.status===409) return "Bài hoặc vị trí ghim đã thay đổi. Tải lại và đối chiếu trước khi lưu.";
    if(error.status===400 || error.status===413) return "Kiểm tra tiêu đề, ảnh và mô tả ảnh, các block, thời gian hoặc giới hạn nội dung.";
    if(error.status===401 || error.status===403) return "Phiên hiện tại chưa có quyền quản trị bảng tin.";
    if(error.status===404) return "Không tìm thấy bài hoặc bản lưu.";
  }
  return "Chưa xác nhận được kết quả. Kiểm tra kết nối và thử lại.";
}

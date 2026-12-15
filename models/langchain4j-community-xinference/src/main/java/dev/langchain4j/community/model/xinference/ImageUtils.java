package dev.langchain4j.community.model.xinference;

import dev.langchain4j.community.model.xinference.client.chat.message.ImageUrl;
import dev.langchain4j.data.image.Image;
import dev.langchain4j.exception.UnsupportedFeatureException;
import java.util.Base64;
import java.util.Objects;

class ImageUtils {

    static final String IMAGE_URL_NOT_SUPPORTED = "Xinference does not support images given by URL; it needs the image"
            + " content. Create the image from the content of a file or from its bytes, for example"
            + " Image.builder().base64Data(base64Data).mimeType(mimeType).build()";

    static byte[] imageByteArray(Image image) {
        if (image.base64Data() != null && !image.base64Data().isBlank()) {
            return Base64.getDecoder().decode(image.base64Data());
        }
        if (image.url() == null) {
            throw new IllegalArgumentException("The image has neither base64 data nor a URL");
        }
        throw new UnsupportedFeatureException(IMAGE_URL_NOT_SUPPORTED);
    }

    static ImageUrl base64Image(Image image, String detailLevel) {
        String url = "";
        if (Objects.nonNull(image.url())) {
            url = image.url().toString();
        } else {
            url = String.format("data:%s;base64,%s", image.mimeType(), image.base64Data());
        }
        return ImageUrl.of(url, ImageUrl.ImageDetail.valueOf(detailLevel));
    }
}

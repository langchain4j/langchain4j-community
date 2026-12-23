package dev.langchain4j.community.model.imagineart.spi;

import dev.langchain4j.community.model.imagineart.ImagineArtImageModel;
import java.util.function.Supplier;

public interface ImagineArtImageModelBuilderFactory extends Supplier<ImagineArtImageModel.Builder> {
}

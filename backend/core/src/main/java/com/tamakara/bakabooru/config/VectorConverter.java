package com.tamakara.bakabooru.config;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.Arrays;
import java.util.stream.Collectors;

@Converter
public class VectorConverter implements AttributeConverter<double[], String> {

    @Override
    public String convertToDatabaseColumn(double[] attribute) {
        if (attribute == null) {
            return null;
        }
        return "[" + Arrays.stream(attribute)
                .mapToObj(String::valueOf)
                .collect(Collectors.joining(",")) + "]";
    }

    @Override
    public double[] convertToEntityAttribute(String dbData) {
        if (dbData == null || dbData.length() < 2) {
            return null;
        }
        String content = dbData.substring(1, dbData.length() - 1).trim();
        if (content.isEmpty()) {
            return new double[0];
        }
        return Arrays.stream(content.split(","))
                .mapToDouble(Double::parseDouble)
                .toArray();
    }
}

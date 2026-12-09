package com.medvet.android.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SpecieDto(val id: Int, val name: String)

@Serializable
data class BreedDto(val id: Int, val name: String, @SerialName("specie_id") val specieId: Int)

@Serializable
data class ColorDto(val id: Int, val name: String, @SerialName("specie_id") val specieId: Int)

@Serializable
data class ContactDto(
    val id: Int = 0,
    val name: String = "",
    val phone: String = "",
    val cellphone: String = "",
)

@Serializable
data class ClientDto(
    val id: Int,
    val name: String,
    val cedula: String = "",
    val email: String? = null,
    val phone: String = "",
    val cellphone: String = "",
    val zipcode: String = "",
    val street: String = "",
    @SerialName("street_complement") val streetComplement: String = "",
    val number: Int? = null,
    val district: String = "",
    val city: String = "",
    val state: String = "",
    val country: String = "PY",
    val note: String = "",
    val contacts: List<ContactDto> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    val warnings: List<String> = emptyList(),
)

@Serializable
data class ClientWriteDto(
    val name: String,
    val cedula: String? = null,
    val email: String? = null,
    val phone: String = "",
    val cellphone: String = "",
    val zipcode: String = "",
    val street: String = "",
    @SerialName("street_complement") val streetComplement: String = "",
    val number: Int? = null,
    val district: String = "",
    val city: String = "",
    val state: String = "",
    val country: String = "PY",
    val note: String = "",
    val contacts: List<ContactDto> = emptyList(),
)

@Serializable
data class ClientPageDto(
    val items: List<ClientDto>,
    val total: Int,
    val limit: Int,
    val offset: Int,
)

@Serializable
data class AnimalDto(
    val id: Int,
    @SerialName("owner_id") val ownerId: Int,
    @SerialName("specie_id") val specieId: Int,
    @SerialName("breed_id") val breedId: Int,
    @SerialName("color_id") val colorId: Int? = null,
    @SerialName("specie_name") val specieName: String = "",
    @SerialName("breed_name") val breedName: String = "",
    @SerialName("color_name") val colorName: String? = null,
    val name: String,
    val sex: String? = null,
    val fur: String? = null,
    val birthdate: String? = null,
    @SerialName("spay_neuter") val spayNeuter: Boolean = false,
    @SerialName("spay_neuter_date") val spayNeuterDate: String? = null,
    val microchip: String = "",
    @SerialName("is_deceased") val isDeceased: Boolean = false,
    val note: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class AnimalWriteDto(
    @SerialName("owner_id") val ownerId: Int,
    @SerialName("specie_id") val specieId: Int,
    @SerialName("breed_id") val breedId: Int,
    @SerialName("color_id") val colorId: Int? = null,
    val name: String,
    val sex: String? = null,
    val fur: String? = null,
    val birthdate: String? = null,
    @SerialName("spay_neuter") val spayNeuter: Boolean = false,
    @SerialName("spay_neuter_date") val spayNeuterDate: String? = null,
    val microchip: String = "",
    @SerialName("is_deceased") val isDeceased: Boolean = false,
    val note: String = "",
)

@Serializable
data class AnimalPageDto(
    val items: List<AnimalDto>,
    val total: Int,
    val limit: Int,
    val offset: Int,
)

@Serializable
data class AnimalDeleteCheckDto(val citas: Int, val total: Int)

@Serializable
data class ClientDeleteCheckDto(val animales: Int, val total: Int)
